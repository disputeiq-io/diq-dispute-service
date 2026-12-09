package io.disputeiq.dispute.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable domain projection of a transactional outbox event pending or published to Kafka. */
public record OutboxEventRecord(
        UUID id,
        TenantId tenantId,
        String aggregateType,
        String aggregateId,
        String eventType,
        String topic,
        String payloadJson,
        String status,
        Instant createdAt,
        Instant publishedAt) {

    public OutboxEventRecord {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(aggregateType, "aggregateType must not be null");
        Objects.requireNonNull(aggregateId, "aggregateId must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(topic, "topic must not be null");
        Objects.requireNonNull(payloadJson, "payloadJson must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
