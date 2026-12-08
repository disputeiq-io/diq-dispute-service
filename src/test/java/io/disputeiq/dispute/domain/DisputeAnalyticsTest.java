package io.disputeiq.dispute.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DisputeAnalyticsTest {

    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

    @Test
    void returnsZeroedAnalyticsAndAllStatesWhenNoCasesExist() {
        DisputeAnalytics analytics = DisputeAnalytics.fromCases(List.of(), NOW);

        assertThat(analytics.totalCases()).isZero();
        assertThat(analytics.openCases()).isZero();
        assertThat(analytics.wonCases()).isZero();
        assertThat(analytics.lostCases()).isZero();
        assertThat(analytics.respondedCases()).isZero();
        assertThat(analytics.acceptedLiabilityCases()).isZero();
        assertThat(analytics.expiredCases()).isZero();
        assertThat(analytics.recoveryRate()).isEqualTo(0.0);
        assertThat(analytics.recoveredAmountCents()).isZero();
        assertThat(analytics.openExposureAmountCents()).isZero();
        assertThat(analytics.totalAmountCents()).isZero();
        assertThat(analytics.overdueOpenCases()).isZero();
        assertThat(analytics.dueWithin24hCases()).isZero();
        assertThat(analytics.stateCounts()).hasSize(DisputeState.values().length);
        assertThat(analytics.stateCounts().values()).allMatch(count -> count == 0L);
    }

    @Test
    void computesCountsAmountsRecoveryRateAndSlaBucketsCorrectly() {
        TenantId tenantId = TenantId.random();
        List<DisputeCase> cases =
                List.of(
                        // Open & overdue (deadline 1h ago)
                        sampleCase(
                                tenantId,
                                "REF-1",
                                1000L,
                                DisputeState.FILED,
                                NOW.minus(Duration.ofHours(1))),
                        // Open & due right now (boundary: inclusive in dueWithin24h)
                        sampleCase(tenantId, "REF-2", 2000L, DisputeState.EVIDENCE_COLLECTION, NOW),
                        // Open & due in 24h (boundary: inclusive in dueWithin24h)
                        sampleCase(
                                tenantId,
                                "REF-3",
                                3000L,
                                DisputeState.AI_TRIAGE,
                                NOW.plus(Duration.ofHours(24))),
                        // Open & due in 25h (neither overdue nor dueWithin24h)
                        sampleCase(
                                tenantId,
                                "REF-4",
                                4000L,
                                DisputeState.AWAITING_REVIEW,
                                NOW.plus(Duration.ofHours(25))),
                        // Responded (non-terminal -> counts toward openCases & openExposure)
                        sampleCase(
                                tenantId,
                                "REF-5",
                                5000L,
                                DisputeState.RESPONDED,
                                NOW.plus(Duration.ofDays(5))),
                        // Won (2 cases) - past deadline should NOT affect overdueOpenCases
                        sampleCase(
                                tenantId,
                                "REF-6",
                                6000L,
                                DisputeState.WON,
                                NOW.minus(Duration.ofDays(2))),
                        sampleCase(
                                tenantId,
                                "REF-7",
                                7000L,
                                DisputeState.WON,
                                NOW.plus(Duration.ofDays(2))),
                        // Lost (1 case)
                        sampleCase(
                                tenantId,
                                "REF-8",
                                8000L,
                                DisputeState.LOST,
                                NOW.minus(Duration.ofHours(3))),
                        // Accepted liability (1 case)
                        sampleCase(
                                tenantId,
                                "REF-9",
                                9000L,
                                DisputeState.ACCEPTED_LIABILITY,
                                NOW.plus(Duration.ofHours(2))),
                        // Expired (1 case)
                        sampleCase(
                                tenantId,
                                "REF-10",
                                10000L,
                                DisputeState.EXPIRED,
                                NOW.minus(Duration.ofDays(1))));

        DisputeAnalytics analytics = DisputeAnalytics.fromCases(cases, NOW);

        assertThat(analytics.totalCases()).isEqualTo(10L);
        assertThat(analytics.openCases()).isEqualTo(5L);
        assertThat(analytics.wonCases()).isEqualTo(2L);
        assertThat(analytics.lostCases()).isEqualTo(1L);
        assertThat(analytics.respondedCases()).isEqualTo(1L);
        assertThat(analytics.acceptedLiabilityCases()).isEqualTo(1L);
        assertThat(analytics.expiredCases()).isEqualTo(1L);
        assertThat(analytics.recoveryRate()).isCloseTo(2.0 / 3.0, within(1e-9));
        assertThat(analytics.recoveredAmountCents()).isEqualTo(13000L);
        assertThat(analytics.openExposureAmountCents()).isEqualTo(15000L);
        assertThat(analytics.totalAmountCents()).isEqualTo(55000L);
        assertThat(analytics.overdueOpenCases()).isEqualTo(1L);
        assertThat(analytics.dueWithin24hCases()).isEqualTo(2L);
        assertThat(analytics.stateCounts())
                .containsEntry(DisputeState.FILED, 1L)
                .containsEntry(DisputeState.EVIDENCE_COLLECTION, 1L)
                .containsEntry(DisputeState.AI_TRIAGE, 1L)
                .containsEntry(DisputeState.AWAITING_REVIEW, 1L)
                .containsEntry(DisputeState.RESPONDED, 1L)
                .containsEntry(DisputeState.WON, 2L)
                .containsEntry(DisputeState.LOST, 1L)
                .containsEntry(DisputeState.ACCEPTED_LIABILITY, 1L)
                .containsEntry(DisputeState.EXPIRED, 1L);
    }

    private static DisputeCase sampleCase(
            TenantId tenantId,
            String ref,
            long amountCents,
            DisputeState state,
            Instant responseDeadline) {
        return new DisputeCase(
                UUID.randomUUID(),
                tenantId,
                "idem-" + ref,
                ref,
                "CARDNET_SYNTH",
                "10.4",
                amountCents,
                "USD",
                "Test Merchant",
                "Test Claim",
                state,
                responseDeadline,
                NOW.minus(Duration.ofDays(3)));
    }
}
