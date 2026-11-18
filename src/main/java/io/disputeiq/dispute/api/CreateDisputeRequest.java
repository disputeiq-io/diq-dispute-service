package io.disputeiq.dispute.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** API payload to file a new dispute case. */
public record CreateDisputeRequest(
        @NotBlank @Size(max = 64) String externalReference,
        @NotBlank @Size(max = 32) String cardNetwork,
        @NotBlank @Size(max = 32) String reasonCode,
        @Positive long amountCents,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @NotBlank @Size(max = 128) String merchantName,
        @NotBlank String cardholderClaim) {}
