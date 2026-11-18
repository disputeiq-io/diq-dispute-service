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
        String idempotencyKey,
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
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    public DisputeCase {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        idempotencyKey = requireNonBlank(idempotencyKey, "idempotencyKey");
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "idempotencyKey exceeds max length of " + MAX_IDEMPOTENCY_KEY_LENGTH);
        }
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
            String idempotencyKey,
            String externalReference,
            String cardNetwork,
            String reasonCode,
            long amountCents,
            String currency,
            String merchantName,
            String cardholderClaim,
            Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        String effectiveKey =
                (idempotencyKey == null || idempotencyKey.isBlank())
                        ? externalReference
                        : idempotencyKey.strip();
        return new DisputeCase(
                UUID.randomUUID(),
                tenantId,
                effectiveKey,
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

    public DisputeCase transitionTo(DisputeState targetState) {
        DisputeState next = state.requireTransitionTo(targetState);
        return new DisputeCase(
                id,
                tenantId,
                idempotencyKey,
                externalReference,
                cardNetwork,
                reasonCode,
                amountCents,
                currency,
                merchantName,
                cardholderClaim,
                next,
                responseDeadline,
                createdAt);
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }
}
