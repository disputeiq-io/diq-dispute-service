package io.disputeiq.dispute.api;

import io.disputeiq.dispute.domain.DisputeState;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** API payload for transitioning up to 50 dispute cases to a target lifecycle state. */
public record BulkTransitionRequest(
        @NotEmpty @Size(max = 50) List<@NotNull UUID> caseIds, @NotNull DisputeState targetState) {}
