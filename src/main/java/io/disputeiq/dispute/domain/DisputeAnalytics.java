package io.disputeiq.dispute.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure domain summary of tenant dispute portfolio KPIs, recovery metrics, and SLA urgency. */
public record DisputeAnalytics(
        long totalCases,
        long openCases,
        long wonCases,
        long lostCases,
        long respondedCases,
        long acceptedLiabilityCases,
        long expiredCases,
        double recoveryRate,
        long recoveredAmountCents,
        long openExposureAmountCents,
        long totalAmountCents,
        long overdueOpenCases,
        long dueWithin24hCases,
        Map<DisputeState, Long> stateCounts) {

    private static final Duration SLA_WARNING_WINDOW = Duration.ofHours(24);

    public DisputeAnalytics {
        EnumMap<DisputeState, Long> copy = new EnumMap<>(DisputeState.class);
        for (DisputeState state : DisputeState.values()) {
            copy.put(state, 0L);
        }
        if (stateCounts != null) {
            copy.putAll(stateCounts);
        }
        stateCounts = Collections.unmodifiableMap(copy);
    }

    public static DisputeAnalytics fromCases(List<DisputeCase> cases, Instant now) {
        Objects.requireNonNull(cases, "cases must not be null");
        Objects.requireNonNull(now, "now must not be null");

        EnumMap<DisputeState, Long> counts = new EnumMap<>(DisputeState.class);
        for (DisputeState state : DisputeState.values()) {
            counts.put(state, 0L);
        }

        Instant warningCutoff = now.plus(SLA_WARNING_WINDOW);
        long openCases = 0L;
        long recoveredAmountCents = 0L;
        long openExposureAmountCents = 0L;
        long totalAmountCents = 0L;
        long overdueOpenCases = 0L;
        long dueWithin24hCases = 0L;

        for (DisputeCase disputeCase : cases) {
            DisputeState state = disputeCase.state();
            counts.merge(state, 1L, Long::sum);
            totalAmountCents += disputeCase.amountCents();

            if (!state.isTerminal()) {
                openCases++;
                openExposureAmountCents += disputeCase.amountCents();
                Instant deadline = disputeCase.responseDeadline();
                if (deadline.isBefore(now)) {
                    overdueOpenCases++;
                } else if (!deadline.isAfter(warningCutoff)) {
                    dueWithin24hCases++;
                }
            } else if (state == DisputeState.WON) {
                recoveredAmountCents += disputeCase.amountCents();
            }
        }

        long wonCases = counts.get(DisputeState.WON);
        long lostCases = counts.get(DisputeState.LOST);
        long decidedCases = wonCases + lostCases;
        double recoveryRate = decidedCases == 0L ? 0.0 : (double) wonCases / decidedCases;

        return new DisputeAnalytics(
                cases.size(),
                openCases,
                wonCases,
                lostCases,
                counts.get(DisputeState.RESPONDED),
                counts.get(DisputeState.ACCEPTED_LIABILITY),
                counts.get(DisputeState.EXPIRED),
                recoveryRate,
                recoveredAmountCents,
                openExposureAmountCents,
                totalAmountCents,
                overdueOpenCases,
                dueWithin24hCases,
                counts);
    }
}
