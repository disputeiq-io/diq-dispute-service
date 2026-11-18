package io.disputeiq.dispute.domain;

/** Raised when a requested dispute lifecycle transition violates the domain state machine. */
public class InvalidDisputeTransitionException extends RuntimeException {

    public InvalidDisputeTransitionException(DisputeState current, DisputeState target) {
        super("Cannot transition dispute from " + current + " to " + target);
    }
}
