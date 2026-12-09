package io.disputeiq.dispute.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.dispute.domain.CaseEventRecord;
import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeCursor;
import io.disputeiq.dispute.domain.DisputePage;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.dispute.domain.OutboxEventRecord;
import io.disputeiq.dispute.domain.TestDataCleanupResult;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
    public DisputePage findPage(
            TenantId tenantId,
            DisputeState stateFilter,
            String searchQuery,
            DisputeCursor cursor,
            int limit) {
        rlsContext.apply(jdbcClient, tenantId);

        Map<String, Object> baseParams = new HashMap<>();
        String baseWhere = buildWhereClause(tenantId, stateFilter, searchQuery, baseParams);

        StringBuilder selectSql =
                new StringBuilder(
                                """
                                SELECT id, tenant_id, idempotency_key, external_reference, card_network,
                                       reason_code, amount_cents, currency, merchant_name,
                                       cardholder_claim, state, response_deadline, created_at
                                  FROM dispute_case
                                """)
                        .append(baseWhere);

        Map<String, Object> pageParams = new HashMap<>(baseParams);
        if (cursor != null) {
            selectSql.append(
                    " AND (created_at < :cursorCreatedAt"
                            + " OR (created_at = :cursorCreatedAt AND id < :cursorId))");
            pageParams.put(
                    "cursorCreatedAt",
                    OffsetDateTime.ofInstant(cursor.createdAt(), ZoneOffset.UTC));
            pageParams.put("cursorId", cursor.id());
        }
        selectSql.append(" ORDER BY created_at DESC, id DESC LIMIT :fetchLimit");
        pageParams.put("fetchLimit", limit + 1);

        List<DisputeCase> rows =
                jdbcClient
                        .sql(selectSql.toString())
                        .params(pageParams)
                        .query(JdbcDisputeCaseRepository::mapRow)
                        .list();

        boolean hasMore = rows.size() > limit;
        List<DisputeCase> items = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = buildNextCursor(items, hasMore);

        String countSql = "SELECT COUNT(*) FROM dispute_case" + baseWhere;
        long totalCount = jdbcClient.sql(countSql).params(baseParams).query(Long.class).single();

        return new DisputePage(items, nextCursor, hasMore, totalCount);
    }

    private static String buildWhereClause(
            TenantId tenantId,
            DisputeState stateFilter,
            String searchQuery,
            Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE tenant_id = :tenantId");
        params.put("tenantId", tenantId.value());

        if (stateFilter != null) {
            where.append(" AND state = :state");
            params.put("state", stateFilter.name());
        }
        if (searchQuery != null && !searchQuery.isBlank()) {
            where.append(
                    " AND (LOWER(external_reference) LIKE :searchPattern ESCAPE '\\'"
                            + " OR LOWER(merchant_name) LIKE :searchPattern ESCAPE '\\'"
                            + " OR LOWER(reason_code) LIKE :searchPattern ESCAPE '\\')");
            params.put("searchPattern", toLikePattern(searchQuery.strip()));
        }
        return where.toString();
    }

    private static String toLikePattern(String raw) {
        String escaped = raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped.toLowerCase(Locale.ROOT) + "%";
    }

    private static String buildNextCursor(List<DisputeCase> items, boolean hasMore) {
        if (!hasMore || items.isEmpty()) {
            return null;
        }
        DisputeCase last = items.getLast();
        return new DisputeCursor(last.createdAt(), last.id()).encode();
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

    @Override
    @Transactional(readOnly = true)
    public List<OutboxEventRecord> findPendingOutboxEvents(TenantId tenantId, int limit) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        rlsContext.apply(jdbcClient, tenantId);
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, aggregate_type, aggregate_id, event_type, topic,
                               payload_json, status, created_at, published_at
                          FROM outbox_event
                         WHERE tenant_id = :tenantId AND status = 'PENDING'
                         ORDER BY created_at ASC, id ASC
                         LIMIT :limit
                        """)
                .param("tenantId", tenantId.value())
                .param("limit", limit)
                .query(JdbcDisputeCaseRepository::mapOutboxRow)
                .list();
    }

    @Override
    @Transactional
    public void markOutboxEventPublished(TenantId tenantId, UUID eventId, Instant publishedAt) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(publishedAt, "publishedAt must not be null");
        rlsContext.apply(jdbcClient, tenantId);
        jdbcClient
                .sql(
                        """
                        UPDATE outbox_event
                           SET status = 'PUBLISHED',
                               published_at = :publishedAt
                         WHERE tenant_id = :tenantId AND id = :eventId AND status = 'PENDING'
                        """)
                .param("publishedAt", OffsetDateTime.ofInstant(publishedAt, ZoneOffset.UTC))
                .param("tenantId", tenantId.value())
                .param("eventId", eventId)
                .update();
    }

    @Override
    @Transactional
    public TestDataCleanupResult deleteAllForTenant(TenantId tenantId) {
        rlsContext.apply(jdbcClient, tenantId);
        int deletedEvents =
                jdbcClient
                        .sql("DELETE FROM outbox_event WHERE tenant_id = :tenantId")
                        .param("tenantId", tenantId.value())
                        .update();
        int deletedCases =
                jdbcClient
                        .sql("DELETE FROM dispute_case WHERE tenant_id = :tenantId")
                        .param("tenantId", tenantId.value())
                        .update();
        return new TestDataCleanupResult(deletedCases, deletedEvents);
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

    private static OutboxEventRecord mapOutboxRow(ResultSet rs, int rowNum) throws SQLException {
        OffsetDateTime publishedAt = rs.getObject("published_at", OffsetDateTime.class);
        return new OutboxEventRecord(
                rs.getObject("id", UUID.class),
                new TenantId(rs.getObject("tenant_id", UUID.class)),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("topic"),
                rs.getString("payload_json"),
                rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                publishedAt != null ? publishedAt.toInstant() : null);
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
