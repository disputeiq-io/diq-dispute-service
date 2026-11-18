package io.disputeiq.dispute;

import static org.assertj.core.api.Assertions.assertThat;

import io.disputeiq.dispute.api.CreateDisputeRequest;
import io.disputeiq.dispute.api.DisputeListResponse;
import io.disputeiq.dispute.api.DisputeResponse;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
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
    void filesAndIsolatesDisputesPerTenant() {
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
                        withTenant(tenantAlpha, request),
                        DisputeResponse.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().tenantId()).isEqualTo(tenantAlpha.value());
        assertThat(created.getBody().state()).isEqualTo("FILED");

        ResponseEntity<DisputeListResponse> alphaList =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        withTenant(tenantAlpha, null),
                        DisputeListResponse.class);
        assertThat(alphaList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(alphaList.getBody()).isNotNull();
        assertThat(alphaList.getBody().items())
                .extracting(DisputeResponse::externalReference)
                .containsExactly("NET-1001");

        ResponseEntity<DisputeListResponse> betaList =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        withTenant(tenantBeta, null),
                        DisputeListResponse.class);
        assertThat(betaList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(betaList.getBody()).isNotNull();
        assertThat(betaList.getBody().items()).isEmpty();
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
    void returnsConflictOnDuplicateExternalReferenceWithinSameTenant() {
        TenantId tenant = TenantId.random();
        CreateDisputeRequest request =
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
                        withTenant(tenant, request),
                        DisputeResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<ProblemDetail> duplicate =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, request),
                        ProblemDetail.class);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicate.getBody()).isNotNull();
        assertThat(duplicate.getBody().getTitle()).isEqualTo("Duplicate Dispute Reference");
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
                        withTenant(tenant, invalid),
                        ProblemDetail.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getTitle()).isEqualTo("Validation Failed");
    }

    private static <T> HttpEntity<T> withTenant(TenantId tenantId, T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, tenantId.toString());
        return new HttpEntity<>(body, headers);
    }
}
