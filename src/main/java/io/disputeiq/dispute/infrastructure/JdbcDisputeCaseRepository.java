package io.disputeiq.dispute.infrastructure;

import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.platform.tenancy.TenantId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC repository enforcing tenant-scoped persistence for {@link DisputeCase}. */
@Repository
public class JdbcDisputeCaseRepository implements DisputeCaseRepository {

    private final JdbcClient jdbcClient;

    public JdbcDisputeCaseRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public DisputeCase save(DisputeCase disputeCase) {
        jdbcClient
                .sql(
                        """
                        INSERT INTO dispute_case (
                            id, tenant_id, external_reference, card_network, reason_code,
                            amount_cents, currency, merchant_name, cardholder_claim,
                            state, response_deadline, created_at
                        ) VALUES (
                            :id, :tenantId, :externalReference, :cardNetwork, :reasonCode,
                            :amountCents, :currency, :merchantName, :cardholderClaim,
                            :state, :responseDeadline, :createdAt
                        )
                        """)
                .param("id", disputeCase.id())
                .param("tenantId", disputeCase.tenantId().value())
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
        return disputeCase;
    }

    @Override
    public List<DisputeCase> findByTenantId(TenantId tenantId) {
        return jdbcClient
                .sql(
                        """
                        SELECT id, tenant_id, external_reference, card_network, reason_code,
                               amount_cents, currency, merchant_name, cardholder_claim,
                               state, response_deadline, created_at
                          FROM dispute_case
                         WHERE tenant_id = :tenantId
                         ORDER BY created_at DESC
                        """)
                .param("tenantId", tenantId.value())
                .query(JdbcDisputeCaseRepository::mapRow)
                .list();
    }

    private static DisputeCase mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new DisputeCase(
                rs.getObject("id", UUID.class),
                new TenantId(rs.getObject("tenant_id", UUID.class)),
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
