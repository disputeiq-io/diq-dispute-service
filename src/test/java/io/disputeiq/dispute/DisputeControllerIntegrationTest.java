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
import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.UriComponentsBuilder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DisputeControllerIntegrationTest {

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private JdbcClient jdbcClient;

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
        assertThat(betaList.getBody().hasMore()).isFalse();
        assertThat(betaList.getBody().nextCursor()).isNull();
        assertThat(betaList.getBody().totalCount()).isZero();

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

    @Test
    void paginatesAcrossPagesInDeterministicOrderWithoutDuplicatesOrSkips() {
        TenantId tenant = TenantId.random();
        List<DisputeResponse> created = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            created.add(fileDispute(tenant, "NET-PAGE-" + i, "10.4-FRAUD", "Page Merchant " + i));
        }

        // Force identical created_at on three disputes to verify (created_at DESC, id DESC)
        // tie-breaker.
        OffsetDateTime sharedTime = OffsetDateTime.of(2026, 12, 2, 10, 0, 0, 0, ZoneOffset.UTC);
        updateCreatedAt(created.get(0).id(), sharedTime.minusMinutes(1));
        updateCreatedAt(created.get(1).id(), sharedTime);
        updateCreatedAt(created.get(2).id(), sharedTime);
        updateCreatedAt(created.get(3).id(), sharedTime);
        updateCreatedAt(created.get(4).id(), sharedTime.plusMinutes(1));

        List<UUID> tiedIdsDesc =
                List.of(created.get(1).id(), created.get(2).id(), created.get(3).id()).stream()
                        .sorted(Comparator.comparing(UUID::toString).reversed())
                        .toList();
        List<UUID> expectedOrder =
                List.of(
                        created.get(4).id(),
                        tiedIdsDesc.get(0),
                        tiedIdsDesc.get(1),
                        tiedIdsDesc.get(2),
                        created.get(0).id());

        ResponseEntity<DisputeListResponse> page1 = getDisputes(tenant, "/api/v1/disputes?limit=2");
        assertThat(page1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page1.getBody()).isNotNull();
        assertThat(page1.getBody().totalCount()).isEqualTo(5L);
        assertThat(page1.getBody().hasMore()).isTrue();
        assertThat(page1.getBody().nextCursor()).isNotBlank();
        assertThat(page1.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(expectedOrder.get(0), expectedOrder.get(1));

        URI page2Uri =
                UriComponentsBuilder.fromPath("/api/v1/disputes")
                        .queryParam("limit", 2)
                        .queryParam("cursor", page1.getBody().nextCursor())
                        .build()
                        .encode()
                        .toUri();
        ResponseEntity<DisputeListResponse> page2 = getDisputes(tenant, page2Uri);
        assertThat(page2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page2.getBody()).isNotNull();
        assertThat(page2.getBody().totalCount()).isEqualTo(5L);
        assertThat(page2.getBody().hasMore()).isTrue();
        assertThat(page2.getBody().nextCursor()).isNotBlank();
        assertThat(page2.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(expectedOrder.get(2), expectedOrder.get(3));

        URI page3Uri =
                UriComponentsBuilder.fromPath("/api/v1/disputes")
                        .queryParam("limit", 2)
                        .queryParam("cursor", page2.getBody().nextCursor())
                        .build()
                        .encode()
                        .toUri();
        ResponseEntity<DisputeListResponse> page3 = getDisputes(tenant, page3Uri);
        assertThat(page3.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page3.getBody()).isNotNull();
        assertThat(page3.getBody().totalCount()).isEqualTo(5L);
        assertThat(page3.getBody().hasMore()).isFalse();
        assertThat(page3.getBody().nextCursor()).isNull();
        assertThat(page3.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(expectedOrder.get(4));
    }

    @Test
    void filtersByStateAndEscapedSearchQuery() {
        TenantId tenant = TenantId.random();
        DisputeResponse alpha = fileDispute(tenant, "NET-ALPHA-100", "10.4-FRAUD", "Acme Cloud");
        DisputeResponse beta =
                fileDispute(tenant, "NET-BETA-200", "13.1-MERCHANDISE", "100% Pure Coffee");
        DisputeResponse gamma = fileDispute(tenant, "NET-GAMMA-300", "10.4-FRAUD", "Beta_Hosting");
        DisputeResponse delta =
                fileDispute(tenant, "NET-DELTA-400", "12.6-DUPLICATE", "Gamma Store");

        transitionDispute(tenant, alpha.id(), DisputeState.EVIDENCE_COLLECTION);
        transitionDispute(tenant, beta.id(), DisputeState.EVIDENCE_COLLECTION);

        ResponseEntity<DisputeListResponse> byState =
                getDisputes(tenant, "/api/v1/disputes?state=EVIDENCE_COLLECTION");
        assertThat(byState.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(byState.getBody()).isNotNull();
        assertThat(byState.getBody().totalCount()).isEqualTo(2L);
        assertThat(byState.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactlyInAnyOrder(alpha.id(), beta.id());

        ResponseEntity<DisputeListResponse> allStates =
                getDisputes(tenant, "/api/v1/disputes?state=ALL");
        assertThat(allStates.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(allStates.getBody()).isNotNull();
        assertThat(allStates.getBody().totalCount()).isEqualTo(4L);

        ResponseEntity<DisputeListResponse> byMerchant =
                getDisputes(tenant, "/api/v1/disputes?q=acme");
        assertThat(byMerchant.getBody()).isNotNull();
        assertThat(byMerchant.getBody().totalCount()).isEqualTo(1L);
        assertThat(byMerchant.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(alpha.id());

        ResponseEntity<DisputeListResponse> byReason =
                getDisputes(tenant, "/api/v1/disputes?q=10.4-fraud");
        assertThat(byReason.getBody()).isNotNull();
        assertThat(byReason.getBody().totalCount()).isEqualTo(2L);
        assertThat(byReason.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactlyInAnyOrder(alpha.id(), gamma.id());

        ResponseEntity<DisputeListResponse> byReference =
                getDisputes(tenant, "/api/v1/disputes?q=net-delta");
        assertThat(byReference.getBody()).isNotNull();
        assertThat(byReference.getBody().totalCount()).isEqualTo(1L);
        assertThat(byReference.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(delta.id());

        // Literal '%' must be escaped so q=% matches only "100% Pure Coffee" and not all rows.
        URI percentSearch =
                UriComponentsBuilder.fromPath("/api/v1/disputes")
                        .queryParam("q", "%")
                        .build()
                        .encode()
                        .toUri();
        ResponseEntity<DisputeListResponse> byPercent = getDisputes(tenant, percentSearch);
        assertThat(byPercent.getBody()).isNotNull();
        assertThat(byPercent.getBody().totalCount()).isEqualTo(1L);
        assertThat(byPercent.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(beta.id());

        // Literal '_' must be escaped so q=_ matches only "Beta_Hosting".
        URI underscoreSearch =
                UriComponentsBuilder.fromPath("/api/v1/disputes")
                        .queryParam("q", "_")
                        .build()
                        .encode()
                        .toUri();
        ResponseEntity<DisputeListResponse> byUnderscore = getDisputes(tenant, underscoreSearch);
        assertThat(byUnderscore.getBody()).isNotNull();
        assertThat(byUnderscore.getBody().totalCount()).isEqualTo(1L);
        assertThat(byUnderscore.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(gamma.id());

        ResponseEntity<DisputeListResponse> combined =
                getDisputes(tenant, "/api/v1/disputes?state=evidence_collection&q=pure&limit=1");
        assertThat(combined.getBody()).isNotNull();
        assertThat(combined.getBody().totalCount()).isEqualTo(1L);
        assertThat(combined.getBody().hasMore()).isFalse();
        assertThat(combined.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactly(beta.id());
    }

    @Test
    void rejectsInvalidCursorInvalidStateAndOutOfRangeLimitWithBadRequest() {
        TenantId tenant = TenantId.random();

        for (String url :
                List.of(
                        "/api/v1/disputes?cursor=not-valid-base64",
                        "/api/v1/disputes?state=NOT_A_STATE",
                        "/api/v1/disputes?limit=0",
                        "/api/v1/disputes?limit=-1",
                        "/api/v1/disputes?limit=101")) {
            ResponseEntity<ProblemDetail> response =
                    restTemplate.exchange(
                            url,
                            HttpMethod.GET,
                            withTenant(tenant, null, null),
                            ProblemDetail.class);
            assertThat(response.getStatusCode())
                    .as("Expected 400 Bad Request for %s", url)
                    .isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getTitle()).isEqualTo("Invalid Dispute Request");
        }
    }

    @Test
    void enforcesTenantIsolationOnPaginatedQueriesAndTotalCount() {
        TenantId tenantAlpha = TenantId.random();
        TenantId tenantBeta = TenantId.random();

        fileDispute(tenantAlpha, "NET-ISO-A1", "10.4", "Alpha One");
        fileDispute(tenantAlpha, "NET-ISO-A2", "10.4", "Alpha Two");
        fileDispute(tenantAlpha, "NET-ISO-A3", "10.4", "Alpha Three");

        DisputeResponse betaOne = fileDispute(tenantBeta, "NET-ISO-B1", "10.4", "Beta One");
        DisputeResponse betaTwo = fileDispute(tenantBeta, "NET-ISO-B2", "10.4", "Beta Two");

        ResponseEntity<DisputeListResponse> alphaPage =
                getDisputes(tenantAlpha, "/api/v1/disputes?limit=2");
        assertThat(alphaPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(alphaPage.getBody()).isNotNull();
        assertThat(alphaPage.getBody().items()).hasSize(2);
        assertThat(alphaPage.getBody().totalCount()).isEqualTo(3L);
        assertThat(alphaPage.getBody().hasMore()).isTrue();
        assertThat(alphaPage.getBody().items())
                .allMatch(item -> item.tenantId().equals(tenantAlpha.value()));

        ResponseEntity<DisputeListResponse> betaPage =
                getDisputes(tenantBeta, "/api/v1/disputes?limit=2");
        assertThat(betaPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(betaPage.getBody()).isNotNull();
        assertThat(betaPage.getBody().items()).hasSize(2);
        assertThat(betaPage.getBody().totalCount()).isEqualTo(2L);
        assertThat(betaPage.getBody().hasMore()).isFalse();
        assertThat(betaPage.getBody().nextCursor()).isNull();
        assertThat(betaPage.getBody().items())
                .extracting(DisputeResponse::id)
                .containsExactlyInAnyOrder(betaOne.id(), betaTwo.id());
    }

    private DisputeResponse fileDispute(
            TenantId tenant, String externalRef, String reasonCode, String merchantName) {
        CreateDisputeRequest req =
                new CreateDisputeRequest(
                        externalRef,
                        "CARDNET_SYNTH",
                        reasonCode,
                        15000L,
                        "USD",
                        merchantName,
                        "Cardholder disputes transaction.");
        ResponseEntity<DisputeResponse> res =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        withTenant(tenant, "idem-" + externalRef, req),
                        DisputeResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody()).isNotNull();
        return res.getBody();
    }

    private void transitionDispute(TenantId tenant, UUID caseId, DisputeState targetState) {
        ResponseEntity<DisputeResponse> res =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/state",
                        HttpMethod.PATCH,
                        withTenant(tenant, null, new TransitionStateRequest(targetState)),
                        DisputeResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<DisputeListResponse> getDisputes(TenantId tenant, String url) {
        return restTemplate.exchange(
                url, HttpMethod.GET, withTenant(tenant, null, null), DisputeListResponse.class);
    }

    private ResponseEntity<DisputeListResponse> getDisputes(TenantId tenant, URI uri) {
        return restTemplate.exchange(
                uri, HttpMethod.GET, withTenant(tenant, null, null), DisputeListResponse.class);
    }

    private void updateCreatedAt(UUID id, OffsetDateTime createdAt) {
        jdbcClient
                .sql("UPDATE dispute_case SET created_at = :createdAt WHERE id = :id")
                .param("createdAt", createdAt)
                .param("id", id)
                .update();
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
