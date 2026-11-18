package io.disputeiq.dispute.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Lifecycle states and valid transitions for a payment dispute case. */
public enum DisputeState {
    FILED,
    EVIDENCE_COLLECTION,
    AI_TRIAGE,
    AWAITING_REVIEW,
    RESPONDED,
    ACCEPTED_LIABILITY,
    WON,
    LOST,
    EXPIRED;

    private static final Map<DisputeState, Set<DisputeState>> ALLOWED_TRANSITIONS =
            buildTransitionTable();

    public boolean canTransitionTo(DisputeState target) {
        Objects.requireNonNull(target, "target state must not be null");
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public DisputeState requireTransitionTo(DisputeState target) {
        if (!canTransitionTo(target)) {
            throw new InvalidDisputeTransitionException(this, target);
        }
        return target;
    }

    public boolean isTerminal() {
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).isEmpty();
    }

    private static Map<DisputeState, Set<DisputeState>> buildTransitionTable() {
        Map<DisputeState, Set<DisputeState>> table = new EnumMap<>(DisputeState.class);
        table.put(FILED, EnumSet.of(EVIDENCE_COLLECTION, EXPIRED));
        table.put(EVIDENCE_COLLECTION, EnumSet.of(AI_TRIAGE, EXPIRED));
        table.put(AI_TRIAGE, EnumSet.of(EVIDENCE_COLLECTION, AWAITING_REVIEW));
        table.put(AWAITING_REVIEW, EnumSet.of(RESPONDED, ACCEPTED_LIABILITY));
        table.put(RESPONDED, EnumSet.of(WON, LOST));
        table.put(ACCEPTED_LIABILITY, EnumSet.noneOf(DisputeState.class));
        table.put(WON, EnumSet.noneOf(DisputeState.class));
        table.put(LOST, EnumSet.noneOf(DisputeState.class));
        table.put(EXPIRED, EnumSet.noneOf(DisputeState.class));
        return Map.copyOf(table);
    }
}
