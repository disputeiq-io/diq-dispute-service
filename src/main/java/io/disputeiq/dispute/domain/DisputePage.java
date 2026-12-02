package io.disputeiq.dispute.domain;

import java.util.List;

/** Keyset-paginated slice of tenant-scoped dispute cases with total matching count. */
public record DisputePage(
        List<DisputeCase> items, String nextCursor, boolean hasMore, long totalCount) {

    public DisputePage {
        items = items == null ? List.of() : List.copyOf(items);
        if (totalCount < 0) {
            throw new IllegalArgumentException("totalCount must not be negative");
        }
    }
}
