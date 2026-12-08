package io.disputeiq.dispute.domain;

/** Pure domain summary of tenant-scoped dispute and outbox rows removed during cleanup. */
public record TestDataCleanupResult(long deletedCases, long deletedEvents) {}
