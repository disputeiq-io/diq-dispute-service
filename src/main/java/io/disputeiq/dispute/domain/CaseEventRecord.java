package io.disputeiq.dispute.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import java.util.UUID;

/** Immutable domain projection of a transactional outbox event recorded for a dispute case. */
public record CaseEventRecord(
        UUID eventId,
        TenantId tenantId,
        UUID caseId,
        String eventType,
        String topic,
        String payloadJson,
        String status,
        Instant createdAt) {}
