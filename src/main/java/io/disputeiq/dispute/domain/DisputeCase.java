package io.disputeiq.dispute.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Pure domain aggregate representing a payment dispute case bound to a single tenant. */
public record DisputeCase(
        UUID id,
        TenantId tenantId,
        String externalReference,
        String cardNetwork,
        String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim,
        DisputeState state,
        Instant responseDeadline,
        Instant createdAt) {

    private static final Duration DEFAULT_RESPONSE_SLA = Duration.ofDays(30);

    public DisputeCase {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        externalReference = requireNonBlank(externalReference, "externalReference");
        cardNetwork = requireNonBlank(cardNetwork, "cardNetwork");
        reasonCode = requireNonBlank(reasonCode, "reasonCode");
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents must be positive");
        }
        currency = requireNonBlank(currency, "currency");
        if (!currency.matches("^[A-Z]{3}$")) {
            throw new IllegalArgumentException("currency must be a 3-letter uppercase ISO code");
        }
        merchantName = requireNonBlank(merchantName, "merchantName");
        cardholderClaim = requireNonBlank(cardholderClaim, "cardholderClaim");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(responseDeadline, "responseDeadline must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public static DisputeCase fileNew(
            TenantId tenantId,
            String externalReference,
            String cardNetwork,
            String reasonCode,
            long amountCents,
            String currency,
            String merchantName,
            String cardholderClaim,
            Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return new DisputeCase(
                UUID.randomUUID(),
                tenantId,
                externalReference,
                cardNetwork,
                reasonCode,
                amountCents,
                currency,
                merchantName,
                cardholderClaim,
                DisputeState.FILED,
                now.plus(DEFAULT_RESPONSE_SLA),
                now);
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }
}
