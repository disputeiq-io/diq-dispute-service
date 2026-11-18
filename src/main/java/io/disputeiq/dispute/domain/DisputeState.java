package io.disputeiq.dispute.domain;

/** Lifecycle states for a payment dispute case. */
public enum DisputeState {
    FILED,
    EVIDENCE_COLLECTION,
    AI_TRIAGE,
    AWAITING_REVIEW,
    RESPONDED,
    ACCEPTED_LIABILITY,
    WON,
    LOST,
    EXPIRED
}
