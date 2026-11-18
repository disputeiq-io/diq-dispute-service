package io.disputeiq.dispute.api;

import io.disputeiq.dispute.domain.DisputeCase;
import java.time.Instant;
import java.util.UUID;

/** API projection of a dispute case. */
public record DisputeResponse(
        UUID id,
        UUID tenantId,
        String externalReference,
        String cardNetwork,
        String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim,
        String state,
        Instant responseDeadline,
        Instant createdAt) {

    public static DisputeResponse fromDomain(DisputeCase disputeCase) {
        return new DisputeResponse(
                disputeCase.id(),
                disputeCase.tenantId().value(),
                disputeCase.externalReference(),
                disputeCase.cardNetwork(),
                disputeCase.reasonCode(),
                disputeCase.amountCents(),
                disputeCase.currency(),
                disputeCase.merchantName(),
                disputeCase.cardholderClaim(),
                disputeCase.state().name(),
                disputeCase.responseDeadline(),
                disputeCase.createdAt());
    }
}
