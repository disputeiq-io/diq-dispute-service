package io.disputeiq.dispute.api;

import io.disputeiq.dispute.domain.DisputeState;
import jakarta.validation.constraints.NotNull;

/** API payload to transition a dispute case to its next lifecycle state. */
public record TransitionStateRequest(@NotNull DisputeState targetState) {}
