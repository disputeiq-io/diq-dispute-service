package io.disputeiq.dispute.application;

/** Raised when an idempotency key is reused with a different request payload. */
public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException(String idempotencyKey) {
        super("Idempotency-Key reused with mismatched payload: " + idempotencyKey);
    }
}
