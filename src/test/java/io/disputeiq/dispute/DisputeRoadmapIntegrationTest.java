package io.disputeiq.dispute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.disputeiq.dispute.api.BulkTransitionRequest;
import io.disputeiq.dispute.api.BulkTransitionResponse;
import io.disputeiq.dispute.api.CreateDisputeRequest;
import io.disputeiq.dispute.api.DisputeListResponse;
import io.disputeiq.dispute.api.DisputeResponse;
import io.disputeiq.dispute.api.TestDataCleanupResponse;
import io.disputeiq.dispute.api.TransitionStateRequest;
import io.disputeiq.dispute.domain.DisputeAnalytics;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.dispute.domain.OutboxEventRecord;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class DisputeRoadmapIntegrationTest {

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private JdbcClient jdbcClient;
    @Autowired private DisputeCaseRepository disputeCaseRepository;

    @Test
    void computesTenantScopedAnalyticsOverHttpWithClockSlaBuckets() {
        TenantId tenantAlpha = TenantId.random();
        TenantId tenantBeta = TenantId.random();

        DisputeResponse alphaOpenOverdue =
                fileDispute(tenantAlpha, "NET-ANA-1", 10000L, "Merchant A1");
        DisputeResponse alphaDueSoon = fileDispute(tenantAlpha, "NET-ANA-2", 20000L, "Merchant A2");
        DisputeResponse alphaWon = fileDispute(tenantAlpha, "NET-ANA-3", 30000L, "Merchant A3");
        DisputeResponse alphaLost = fileDispute(tenantAlpha, "NET-ANA-4", 40000L, "Merchant A4");
        fileDispute(tenantBeta, "NET-ANA-B1", 99900L, "Merchant B1");

        // Transition alphaWon -> WON and alphaLost -> LOST
        advanceToResponded(tenantAlpha, alphaWon.id());
        transition(tenantAlpha, alphaWon.id(), DisputeState.WON);
        advanceToResponded(tenantAlpha, alphaLost.id());
        transition(tenantAlpha, alphaLost.id(), DisputeState.LOST);

        // Make alphaOpenOverdue overdue and alphaDueSoon due within 12 hours.
        OffsetDateTime nowUtc = OffsetDateTime.now(ZoneOffset.UTC);
        updateDeadline(alphaOpenOverdue.id(), nowUtc.minusHours(2));
        updateDeadline(alphaDueSoon.id(), nowUtc.plusHours(12));

        ResponseEntity<DisputeAnalytics> response =
                restTemplate.exchange(
                        "/api/v1/disputes/analytics",
                        HttpMethod.GET,
                        withTenant(tenantAlpha, null),
                        DisputeAnalytics.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DisputeAnalytics analytics = response.getBody();
        assertThat(analytics).isNotNull();
        assertThat(analytics.totalCases()).isEqualTo(4L);
        assertThat(analytics.openCases()).isEqualTo(2L);
        assertThat(analytics.wonCases()).isEqualTo(1L);
        assertThat(analytics.lostCases()).isEqualTo(1L);
        assertThat(analytics.recoveryRate()).isCloseTo(0.5, within(1e-9));
        assertThat(analytics.recoveredAmountCents()).isEqualTo(30000L);
        assertThat(analytics.openExposureAmountCents()).isEqualTo(30000L);
        assertThat(analytics.totalAmountCents()).isEqualTo(100000L);
        assertThat(analytics.overdueOpenCases()).isEqualTo(1L);
        assertThat(analytics.dueWithin24hCases()).isEqualTo(1L);
        assertThat(analytics.stateCounts())
                .containsEntry(DisputeState.FILED, 2L)
                .containsEntry(DisputeState.WON, 1L)
                .containsEntry(DisputeState.LOST, 1L);

        // Tenant Beta only sees its single case.
        ResponseEntity<DisputeAnalytics> betaResponse =
                restTemplate.exchange(
                        "/api/v1/disputes/analytics",
                        HttpMethod.GET,
                        withTenant(tenantBeta, null),
                        DisputeAnalytics.class);
        assertThat(betaResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(betaResponse.getBody()).isNotNull();
        assertThat(betaResponse.getBody().totalCases()).isEqualTo(1L);
        assertThat(betaResponse.getBody().totalAmountCents()).isEqualTo(99900L);
    }

    @Test
    void bulkTransitionsIsolateNotFoundInvalidTransitionAndCrossTenantCases() {
        TenantId tenantAlpha = TenantId.random();
        TenantId tenantBeta = TenantId.random();

        DisputeResponse c1 = fileDispute(tenantAlpha, "NET-BLK-1", 10000L, "Merchant B1");
        DisputeResponse c2 = fileDispute(tenantAlpha, "NET-BLK-2", 20000L, "Merchant B2");
        DisputeResponse c3Invalid = fileDispute(tenantAlpha, "NET-BLK-3", 30000L, "Merchant B3");
        DisputeResponse betaCase = fileDispute(tenantBeta, "NET-BLK-BETA", 40000L, "Merchant Beta");
        UUID missingId = UUID.randomUUID();

        transition(tenantAlpha, c1.id(), DisputeState.EVIDENCE_COLLECTION);
        transition(tenantAlpha, c1.id(), DisputeState.AI_TRIAGE);
        transition(tenantAlpha, c2.id(), DisputeState.EVIDENCE_COLLECTION);
        transition(tenantAlpha, c2.id(), DisputeState.AI_TRIAGE);
        transition(tenantBeta, betaCase.id(), DisputeState.EVIDENCE_COLLECTION);
        transition(tenantBeta, betaCase.id(), DisputeState.AI_TRIAGE);

        BulkTransitionRequest request =
                new BulkTransitionRequest(
                        List.of(c1.id(), c2.id(), c3Invalid.id(), betaCase.id(), missingId),
                        DisputeState.AWAITING_REVIEW);

        ResponseEntity<BulkTransitionResponse> response =
                restTemplate.exchange(
                        "/api/v1/disputes/bulk-transition",
                        HttpMethod.POST,
                        withTenant(tenantAlpha, request),
                        BulkTransitionResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().succeeded()).containsExactly(c1.id(), c2.id());
        assertThat(response.getBody().failed())
                .extracting(BulkTransitionResponse.FailedTransition::caseId)
                .containsExactly(c3Invalid.id(), betaCase.id(), missingId);
        assertThat(response.getBody().failed())
                .allMatch(failure -> failure.reason() != null && !failure.reason().isBlank());

        assertThat(getDispute(tenantAlpha, c1.id()).state()).isEqualTo("AWAITING_REVIEW");
        assertThat(getDispute(tenantAlpha, c2.id()).state()).isEqualTo("AWAITING_REVIEW");
        assertThat(getDispute(tenantAlpha, c3Invalid.id()).state()).isEqualTo("FILED");
        assertThat(getDispute(tenantBeta, betaCase.id()).state()).isEqualTo("AI_TRIAGE");
    }

    @Test
    void rejectsEmptyOversizedAndNullTargetBulkTransitionRequests() {
        TenantId tenant = TenantId.random();

        BulkTransitionRequest emptyIds =
                new BulkTransitionRequest(List.of(), DisputeState.EVIDENCE_COLLECTION);
        List<UUID> tooManyIds = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID()).toList();
        BulkTransitionRequest oversized =
                new BulkTransitionRequest(tooManyIds, DisputeState.EVIDENCE_COLLECTION);
        BulkTransitionRequest nullTarget =
                new BulkTransitionRequest(List.of(UUID.randomUUID()), null);

        for (BulkTransitionRequest invalid : List.of(emptyIds, oversized, nullTarget)) {
            ResponseEntity<ProblemDetail> response =
                    restTemplate.exchange(
                            "/api/v1/disputes/bulk-transition",
                            HttpMethod.POST,
                            withTenant(tenant, invalid),
                            ProblemDetail.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getTitle()).isEqualTo("Validation Failed");
        }
    }

    @Test
    void deletesOnlyQaE2eTenantDataInLocalEnvironmentAndForbidsOtherTenants() {
        TenantId qaTenant = TenantId.of("33333333-3333-3333-3333-333333333333");
        TenantId otherTenant = TenantId.random();

        // Ensure clean QA tenant baseline in case any earlier test used it.
        restTemplate.exchange(
                "/api/v1/disputes/test-data",
                HttpMethod.DELETE,
                withTenant(qaTenant, null),
                TestDataCleanupResponse.class);

        DisputeResponse qaOne = fileDispute(qaTenant, "NET-QA-1", 10000L, "QA Merchant 1");
        fileDispute(qaTenant, "NET-QA-2", 20000L, "QA Merchant 2");
        transition(qaTenant, qaOne.id(), DisputeState.EVIDENCE_COLLECTION);

        fileDispute(otherTenant, "NET-OTHER-1", 50000L, "Other Merchant");

        ResponseEntity<ProblemDetail> forbidden =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        withTenant(otherTenant, null),
                        ProblemDetail.class);
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody()).isNotNull();
        assertThat(forbidden.getBody().getType())
                .isEqualTo(URI.create("https://disputeiq.io/errors/test-data-cleanup-forbidden"));

        ResponseEntity<TestDataCleanupResponse> cleanup =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        withTenant(qaTenant, null),
                        TestDataCleanupResponse.class);
        assertThat(cleanup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cleanup.getBody()).isNotNull();
        assertThat(cleanup.getBody().deletedCases()).isEqualTo(2L);
        assertThat(cleanup.getBody().deletedEvents()).isEqualTo(3L);

        ResponseEntity<DisputeListResponse> qaAfter =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        withTenant(qaTenant, null),
                        DisputeListResponse.class);
        assertThat(qaAfter.getBody()).isNotNull();
        assertThat(qaAfter.getBody().totalCount()).isZero();

        ResponseEntity<DisputeListResponse> otherAfter =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        withTenant(otherTenant, null),
                        DisputeListResponse.class);
        assertThat(otherAfter.getBody()).isNotNull();
        assertThat(otherAfter.getBody().totalCount()).isEqualTo(1L);

        ResponseEntity<TestDataCleanupResponse> secondCleanup =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        withTenant(qaTenant, null),
                        TestDataCleanupResponse.class);
        assertThat(secondCleanup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondCleanup.getBody()).isNotNull();
        assertThat(secondCleanup.getBody().deletedCases()).isZero();
        assertThat(secondCleanup.getBody().deletedEvents()).isZero();
    }

    @Test
    void findsPendingOutboxEventsAndMarksPublishedScopedByTenant() {
        TenantId tenantAlpha = TenantId.random();
        TenantId tenantBeta = TenantId.random();

        DisputeResponse alphaCase =
                fileDispute(tenantAlpha, "NET-OUTBOX-A1", 15000L, "Alpha Outbox Merchant");
        transition(tenantAlpha, alphaCase.id(), DisputeState.EVIDENCE_COLLECTION);
        DisputeResponse betaCase =
                fileDispute(tenantBeta, "NET-OUTBOX-B1", 25000L, "Beta Outbox Merchant");

        List<OutboxEventRecord> alphaFirstOnly =
                disputeCaseRepository.findPendingOutboxEvents(tenantAlpha, 1);
        assertThat(alphaFirstOnly).hasSize(1);

        List<OutboxEventRecord> alphaPending =
                disputeCaseRepository.findPendingOutboxEvents(tenantAlpha, 10);
        assertThat(alphaPending).hasSize(2);
        assertThat(alphaPending)
                .allSatisfy(
                        record -> {
                            assertThat(record.tenantId()).isEqualTo(tenantAlpha);
                            assertThat(record.aggregateType()).isEqualTo("DISPUTE_CASE");
                            assertThat(record.aggregateId()).isEqualTo(alphaCase.id().toString());
                            assertThat(record.status()).isEqualTo("PENDING");
                            assertThat(record.publishedAt()).isNull();
                            assertThat(record.payloadJson()).isNotBlank();
                        });
        assertThat(alphaPending.get(0).topic()).isEqualTo("dispute.case.filed.v1");
        assertThat(alphaPending.get(1).topic()).isEqualTo("dispute.case.state-changed.v1");

        // Attempting to mark Alpha's event under Beta's tenant scope must not publish Alpha's row.
        Instant publishedAt = Instant.parse("2026-12-09T12:00:00Z");
        disputeCaseRepository.markOutboxEventPublished(
                tenantBeta, alphaPending.get(0).id(), publishedAt);
        assertThat(disputeCaseRepository.findPendingOutboxEvents(tenantAlpha, 10)).hasSize(2);

        // Marking under Alpha's tenant transitions only that event to PUBLISHED.
        disputeCaseRepository.markOutboxEventPublished(
                tenantAlpha, alphaPending.get(0).id(), publishedAt);

        List<OutboxEventRecord> alphaRemaining =
                disputeCaseRepository.findPendingOutboxEvents(tenantAlpha, 10);
        assertThat(alphaRemaining)
                .extracting(OutboxEventRecord::id)
                .containsExactly(alphaPending.get(1).id());

        List<OutboxEventRecord> betaPending =
                disputeCaseRepository.findPendingOutboxEvents(tenantBeta, 10);
        assertThat(betaPending)
                .singleElement()
                .satisfies(
                        record ->
                                assertThat(record.aggregateId())
                                        .isEqualTo(betaCase.id().toString()));
    }

    private DisputeResponse getDispute(TenantId tenant, UUID caseId) {
        ResponseEntity<DisputeResponse> res =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId,
                        HttpMethod.GET,
                        withTenant(tenant, null),
                        DisputeResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        return res.getBody();
    }

    private DisputeResponse fileDispute(
            TenantId tenant, String externalRef, long amountCents, String merchantName) {
        CreateDisputeRequest req =
                new CreateDisputeRequest(
                        externalRef,
                        "CARDNET_SYNTH",
                        "10.4-FRAUD",
                        amountCents,
                        "USD",
                        merchantName,
                        "Cardholder disputes transaction.");
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, tenant.toString());
        headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, "idem-" + externalRef);
        ResponseEntity<DisputeResponse> res =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>(req, headers),
                        DisputeResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody()).isNotNull();
        return res.getBody();
    }

    private void advanceToResponded(TenantId tenant, UUID caseId) {
        transition(tenant, caseId, DisputeState.EVIDENCE_COLLECTION);
        transition(tenant, caseId, DisputeState.AI_TRIAGE);
        transition(tenant, caseId, DisputeState.AWAITING_REVIEW);
        transition(tenant, caseId, DisputeState.RESPONDED);
    }

    private void transition(TenantId tenant, UUID caseId, DisputeState targetState) {
        ResponseEntity<DisputeResponse> res =
                restTemplate.exchange(
                        "/api/v1/disputes/" + caseId + "/state",
                        HttpMethod.PATCH,
                        withTenant(tenant, new TransitionStateRequest(targetState)),
                        DisputeResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private void updateDeadline(UUID id, OffsetDateTime responseDeadline) {
        jdbcClient
                .sql("UPDATE dispute_case SET response_deadline = :deadline WHERE id = :id")
                .param("deadline", responseDeadline)
                .param("id", id)
                .update();
    }

    private static <T> HttpEntity<T> withTenant(TenantId tenantId, T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, tenantId.toString());
        return new HttpEntity<>(body, headers);
    }
}
