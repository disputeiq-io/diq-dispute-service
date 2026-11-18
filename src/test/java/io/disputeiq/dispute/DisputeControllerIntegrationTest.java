package io.disputeiq.dispute;

import static org.assertj.core.api.Assertions.assertThat;

import io.disputeiq.dispute.api.CaseEventListResponse;
import io.disputeiq.dispute.api.CreateDisputeRequest;
import io.disputeiq.dispute.api.DisputeListResponse;
import io.disputeiq.dispute.api.DisputeResponse;
import io.disputeiq.dispute.api.TransitionStateRequest;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DisputeControllerIntegrationTest {

    @Autowired private TestRestTemplate restTemplate;

    @Test
    void filesIsolatesAndTransitionsDisputesPerTenant() {
        TenantId tenantAlpha = TenantId.random();
        TenantId tenantBeta = TenantId.random();

        CreateDisputeRequest request =
                new CreateDisputeRequest(
                        "NET-1001",
                        "CARDNET_SYNTH",
                        "10.4-CARD-ABSENT-FRAUD",
                        48500L,
                        "USD",
                        "CloudScale Hosting",
                        "Cardholder denies online subscription charge.");

        ResponseEntity<DisputeResponse> created =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenantAlpha, "idem-alpha-1", request),
                        DisputeResponse.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("false");
        assertThat(created.getBody()).isNotNull();
        UUID caseId = created.getBody().id();
        assertThat(created.getBody().tenantId()).isEqualTo(tenantAlpha.value());
        assertThat(created.getBody().state()).isEqualTo("FILED");

        // Replaying with the same tenant + Idempotency-Key returns the same dispute id.
        ResponseEntity<DisputeResponse> replayed =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenantAlpha, "idem-alpha-1", request),
                        DisputeResponse.class);
        assertThat(replayed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replayed.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("true");
        assertThat(replayed.getBody()).isNotNull();
        assertThat(replayed.getBody().id()).isEqualTo(caseId);

        // Tenant Alpha can inspect and transition the dispute state.
        ResponseEntity<DisputeResponse> transitioned =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/state",
                        HttpMethod.PATCH,
                        withTenant(
                                tenantAlpha,
                                null,
                                new TransitionStateRequest(DisputeState.EVIDENCE_COLLECTION)),
                        DisputeResponse.class);
        assertThat(transitioned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(transitioned.getBody()).isNotNull();
        assertThat(transitioned.getBody().state()).isEqualTo("EVIDENCE_COLLECTION");

        // Invalid transition returns 409 Conflict ProblemDetail.
        ResponseEntity<ProblemDetail> invalidTransition =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/state",
                        HttpMethod.PATCH,
                        withTenant(tenantAlpha, null, new TransitionStateRequest(DisputeState.WON)),
                        ProblemDetail.class);
        assertThat(invalidTransition.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Tenant Beta cannot list or fetch Tenant Alpha's case.
        ResponseEntity<DisputeListResponse> betaList =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        withTenant(tenantBeta, null, null),
                        DisputeListResponse.class);
        assertThat(betaList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(betaList.getBody()).isNotNull();
        assertThat(betaList.getBody().items()).isEmpty();

        ResponseEntity<ProblemDetail> crossTenantFetch =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId,
                        HttpMethod.GET,
                        withTenant(tenantBeta, null, null),
                        ProblemDetail.class);
        assertThat(crossTenantFetch.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<CaseEventListResponse> alphaEvents =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/events",
                        HttpMethod.GET,
                        withTenant(tenantAlpha, null, null),
                        CaseEventListResponse.class);
        assertThat(alphaEvents.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(alphaEvents.getBody()).isNotNull();
        assertThat(alphaEvents.getBody().events()).hasSize(2);
        assertThat(alphaEvents.getBody().events().get(0).topic())
                .isEqualTo("dispute.case.filed.v1");
        assertThat(alphaEvents.getBody().events().get(1).topic())
                .isEqualTo("dispute.case.state-changed.v1");

        ResponseEntity<ProblemDetail> betaEvents =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/events",
                        HttpMethod.GET,
                        withTenant(tenantBeta, null, null),
                        ProblemDetail.class);
        assertThat(betaEvents.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsMissingOrMalformedTenantHeaderWithProblemDetail() {
        ResponseEntity<ProblemDetail> missing =
                restTemplate.getForEntity("/api/v1/disputes", ProblemDetail.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().getTitle()).isEqualTo("Invalid Tenant Header");

        HttpHeaders badHeaders = new HttpHeaders();
        badHeaders.set(CorrelationHeaders.TENANT_ID, "not-a-uuid");
        ResponseEntity<ProblemDetail> malformed =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        new HttpEntity<>(badHeaders),
                        ProblemDetail.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void returnsConflictOnDuplicateExternalReferenceAnd422OnIdempotencyMismatch() {
        TenantId tenant = TenantId.random();
        CreateDisputeRequest firstReq =
                new CreateDisputeRequest(
                        "NET-DUP-2001",
                        "CARDNET_SYNTH",
                        "12.6-DUPLICATE-PROCESSING",
                        12000L,
                        "USD",
                        "Metro Transit",
                        "Charged twice.");

        ResponseEntity<DisputeResponse> first =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, "idem-dup-1", firstReq),
                        DisputeResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Same externalReference under a DIFFERENT idempotency key hits DB unique constraint (409).
        ResponseEntity<ProblemDetail> duplicateRef =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, "idem-dup-2", firstReq),
                        ProblemDetail.class);
        assertThat(duplicateRef.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicateRef.getBody()).isNotNull();
        assertThat(duplicateRef.getBody().getTitle()).isEqualTo("Duplicate Dispute Reference");

        // Same idempotency key with DIFFERENT payload returns 422 Unprocessable Entity.
        CreateDisputeRequest mutatedReq =
                new CreateDisputeRequest(
                        "NET-DUP-2001",
                        "CARDNET_SYNTH",
                        "12.6-DUPLICATE-PROCESSING",
                        99999L,
                        "USD",
                        "Metro Transit",
                        "Charged twice.");
        ResponseEntity<ProblemDetail> mismatch =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, "idem-dup-1", mutatedReq),
                        ProblemDetail.class);
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void rejectsInvalidPayloadWithBadRequest() {
        TenantId tenant = TenantId.random();
        CreateDisputeRequest invalid =
                new CreateDisputeRequest(
                        "NET-BAD-3001", "CARDNET_SYNTH", "10.4", -10L, "US", "Merchant", "Claim");

        ResponseEntity<ProblemDetail> response =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, "idem-bad-1", invalid),
                        ProblemDetail.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getTitle()).isEqualTo("Validation Failed");
    }

    private static <T> HttpEntity<T> withTenant(TenantId tenantId, String idempotencyKey, T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, tenantId.toString());
        if (idempotencyKey != null) {
            headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, idempotencyKey);
        }
        return new HttpEntity<>(body, headers);
    }
}
