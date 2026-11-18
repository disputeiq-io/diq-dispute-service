package io.disputeiq.dispute.application;

import java.util.UUID;

/** Raised when a requested dispute case does not exist for the current tenant. */
public class DisputeNotFoundException extends RuntimeException {

    public DisputeNotFoundException(UUID caseId) {
        super("Dispute case not found: " + caseId);
    }
}
