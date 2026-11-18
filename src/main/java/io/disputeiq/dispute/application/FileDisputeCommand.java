package io.disputeiq.dispute.application;

/** Application command to file a new dispute case for the active tenant. */
public record FileDisputeCommand(
        String externalReference,
        String cardNetwork,
        String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim) {}
