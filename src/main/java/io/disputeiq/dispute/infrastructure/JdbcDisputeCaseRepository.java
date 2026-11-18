package io.disputeiq.dispute.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.dispute.domain.CaseEventRecord;
import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.events.v1.DisputeCaseFiledEvent;
import io.disputeiq.events.v1.DisputeCaseStateChangedEvent;
import io.disputeiq.events.v1.TopicNames;
import io.disputeiq.platform.tenancy.TenantId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC repository enforcing tenant-scoped persistence and PostgreSQL RLS context binding. */
@Repository
public class JdbcDisputeCaseRepository implements DisputeCaseRepository {

    private final JdbcClient jdbcClient;
    private final TenantRlsContext rlsContext;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public JdbcDisputeCaseRepository(
            JdbcClient jdbcClient,
            TenantRlsContext rlsContext,
            ObjectMapper objectMapper,
            Clock clock) {
        this.jdbcClient = jdbcClient;
        this.rlsContext = rlsContext;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    @Transactional
    public DisputeCase save(DisputeCase disputeCase) {
        rlsContext.apply(jdbcClient, disputeCase.tenantId());
        jdbcClient
                .sql(
                        """
                        INSERT INTO dispute_case (
                            id, tenant_id, idempotency_key, external_reference, card_network,
                            reason_code, amount_cents, currency, merchant_name, cardholder_claim,
                            state, response_deadline, created_at
                        ) VALUES (
                            :id, :tenantId, :idempotencyKey, :externalReference, :cardNetwork,
                            :reasonCode, :amountCents, :currency, :merchantName, :cardholderClaim,
                            :state, :responseDeadline, :createdAt
                        )
                        """)
                .param("id", disputeCase.id())
                .param("tenantId", disputeCase.tenantId().value())
                .param("idempotencyKey", disputeCase.idempotencyKey())
                .param("externalReference", disputeCase.externalReference())
                .param("cardNetwork", disputeCase.cardNetwork())
                .param("reasonCode", disputeCase.reasonCode())
                .param("amountCents", disputeCase.amountCents())
                .param("currency", disputeCase.currency())
                .param("merchantName", disputeCase.merchantName())
                .param("cardholderClaim", disputeCase.cardholderClaim())
                .param("state", disputeCase.state().name())
                .param(
                        "responseDeadline",
                        OffsetDateTime.ofInstant(disputeCase.responseDeadline(), ZoneOffset.UTC))
                .param(
                        "createdAt",
                        OffsetDateTime.ofInstant(disputeCase.createdAt(), ZoneOffset.UTC))
                .update();
        UUID eventId = UUID.randomUUID();
        DisputeCaseFiledEvent payload =
                new DisputeCaseFiledEvent(
                        eventId.toString(),
                        disputeCase.tenantId().toString(),
                        disputeCase.id().toString(),
                        disputeCase.externalReference(),
                        disputeCase.merchantName(),
                        disputeCase.reasonCode(),
                        disputeCase.amountCents(),
                        disputeCase.currency(),
                        disputeCase.state().name(),
                        disputeCase.createdAt().toString());
        insertOutboxEvent(
                eventId,
                disputeCase.tenantId(),
                disputeCase.id(),
                TopicNames.DISPUTE_CASE_FILED_V1,
                payload,
                disputeCase.createdAt());
        return disputeCase;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DisputeCase> findByTenantId(TenantId tenantId) {
        rlsContext.apply(jdbcClient, tenantId);
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, idempotency_key, external_reference, card_network,
                               reason_code, amount_cents, currency, merchant_name,
                               cardholder_claim, state, response_deadline, created_at
                          FROM dispute_case
                         WHERE tenant_id = :tenantId
                         ORDER BY created_at DESC
                        """)
                .param("tenantId", tenantId.value())
                .query(JdbcDisputeCaseRepository::mapRow)
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DisputeCase> findById(TenantId tenantId, UUID id) {
        rlsContext.apply(jdbcClient, tenantId);
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, idempotency_key, external_reference, card_network,
                               reason_code, amount_cents, currency, merchant_name,
                               cardholder_claim, state, response_deadline, created_at
                          FROM dispute_case
                         WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId.value())
                .param("id", id)
                .query(JdbcDisputeCaseRepository::mapRow)
                .optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DisputeCase> findByIdempotencyKey(TenantId tenantId, String idempotencyKey) {
        rlsContext.apply(jdbcClient, tenantId);
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, idempotency_key, external_reference, card_network,
                               reason_code, amount_cents, currency, merchant_name,
                               cardholder_claim, state, response_deadline, created_at
                          FROM dispute_case
                         WHERE tenant_id = :tenantId AND idempotency_key = :idempotencyKey
                        """)
                .param("tenantId", tenantId.value())
                .param("idempotencyKey", idempotencyKey)
                .query(JdbcDisputeCaseRepository::mapRow)
                .optional();
    }

    @Override
    @Transactional
    public DisputeCase updateState(DisputeCase disputeCase, DisputeState previousState) {
        rlsContext.apply(jdbcClient, disputeCase.tenantId());
        jdbcClient
                .sql(
                        """
                        UPDATE dispute_case
                           SET state = :state
                         WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("state", disputeCase.state().name())
                .param("tenantId", disputeCase.tenantId().value())
                .param("id", disputeCase.id())
                .update();
        Instant now = clock.instant();
        UUID eventId = UUID.randomUUID();
        DisputeCaseStateChangedEvent payload =
                new DisputeCaseStateChangedEvent(
                        eventId.toString(),
                        disputeCase.tenantId().toString(),
                        disputeCase.id().toString(),
                        previousState.name(),
                        disputeCase.state().name(),
                        null,
                        now.toString());
        insertOutboxEvent(
                eventId,
                disputeCase.tenantId(),
                disputeCase.id(),
                TopicNames.DISPUTE_CASE_STATE_CHANGED_V1,
                payload,
                now);
        return disputeCase;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CaseEventRecord> findEventsByCaseId(TenantId tenantId, UUID caseId) {
        rlsContext.apply(jdbcClient, tenantId);
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, aggregate_id, event_type, topic, payload_json,
                               status, created_at
                          FROM outbox_event
                         WHERE tenant_id = :tenantId AND aggregate_id = :aggregateId
                         ORDER BY created_at ASC
                        """)
                .param("tenantId", tenantId.value())
                .param("aggregateId", caseId.toString())
                .query(JdbcDisputeCaseRepository::mapEventRow)
                .list();
    }

    private void insertOutboxEvent(
            UUID eventId,
            TenantId tenantId,
            UUID caseId,
            String topic,
            Object payload,
            Instant occurredAt) {
        jdbcClient
                .sql(
                        """
                        INSERT INTO outbox_event (
                            id, tenant_id, aggregate_type, aggregate_id,
                            event_type, topic, payload_json, status, created_at
                        ) VALUES (
                            :id, :tenantId, :aggregateType, :aggregateId,
                            :eventType, :topic, :payloadJson, :status, :createdAt
                        )
                        """)
                .param("id", eventId)
                .param("tenantId", tenantId.value())
                .param("aggregateType", "DISPUTE_CASE")
                .param("aggregateId", caseId.toString())
                .param("eventType", topic)
                .param("topic", topic)
                .param("payloadJson", serializePayload(payload))
                .param("status", "PENDING")
                .param("createdAt", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC))
                .update();
    }

    private String serializePayload(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox payload", ex);
        }
    }

    private static CaseEventRecord mapEventRow(ResultSet rs, int rowNum) throws SQLException {
        return new CaseEventRecord(
                rs.getObject("id", UUID.class),
                new TenantId(rs.getObject("tenant_id", UUID.class)),
                UUID.fromString(rs.getString("aggregate_id")),
                rs.getString("event_type"),
                rs.getString("topic"),
                rs.getString("payload_json"),
                rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static DisputeCase mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new DisputeCase(
                rs.getObject("id", UUID.class),
                new TenantId(rs.getObject("tenant_id", UUID.class)),
                rs.getString("idempotency_key"),
                rs.getString("external_reference"),
                rs.getString("card_network"),
                rs.getString("reason_code"),
                rs.getLong("amount_cents"),
                rs.getString("currency"),
                rs.getString("merchant_name"),
                rs.getString("cardholder_claim"),
                DisputeState.valueOf(rs.getString("state")),
                rs.getObject("response_deadline", OffsetDateTime.class).toInstant(),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
