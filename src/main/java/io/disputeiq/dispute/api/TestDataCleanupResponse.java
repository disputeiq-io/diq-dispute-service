package io.disputeiq.dispute.api;

/** API response reporting deleted dispute cases and outbox events for QA tenant cleanup. */
public record TestDataCleanupResponse(long deletedCases, long deletedEvents) {}
