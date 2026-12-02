package io.disputeiq.dispute.api;

import java.util.List;

/** Paginated response wrapper for tenant-scoped dispute cases. */
public record DisputeListResponse(
        List<DisputeResponse> items, String nextCursor, boolean hasMore, long totalCount) {}
