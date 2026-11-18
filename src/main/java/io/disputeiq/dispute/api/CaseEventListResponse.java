package io.disputeiq.dispute.api;

import io.disputeiq.dispute.domain.CaseEventRecord;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** REST response wrapping the outbox event history for a tenant-owned dispute case. */
public record CaseEventListResponse(UUID caseId, List<CaseEventResponse> events) {

    public record CaseEventResponse(
            UUID eventId,
            UUID tenantId,
            UUID caseId,
            String eventType,
            String topic,
            String payloadJson,
            String status,
            Instant createdAt) {

        public static CaseEventResponse fromDomain(CaseEventRecord record) {
            return new CaseEventResponse(
                    record.eventId(),
                    record.tenantId().value(),
                    record.caseId(),
                    record.eventType(),
                    record.topic(),
                    record.payloadJson(),
                    record.status(),
                    record.createdAt());
        }
    }
}
