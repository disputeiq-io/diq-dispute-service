package io.disputeiq.dispute.api;

import java.util.List;
import java.util.UUID;

/** API response summarizing per-case successes and isolated failures for a bulk transition. */
public record BulkTransitionResponse(List<UUID> succeeded, List<FailedTransition> failed) {

    public BulkTransitionResponse {
        succeeded = succeeded == null ? List.of() : List.copyOf(succeeded);
        failed = failed == null ? List.of() : List.copyOf(failed);
    }

    /** Per-case failure detail returned when a case could not be transitioned. */
    public record FailedTransition(UUID caseId, String reason) {}
}
