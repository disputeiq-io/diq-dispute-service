package io.disputeiq.dispute.api;

import java.util.List;

/** Paginated/wrapped response list of dispute cases. */
public record DisputeListResponse(List<DisputeResponse> items) {}
