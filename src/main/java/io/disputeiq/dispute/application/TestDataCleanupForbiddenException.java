package io.disputeiq.dispute.application;

/** Raised when QA test-data cleanup is attempted outside the allowed local QA tenant. */
public class TestDataCleanupForbiddenException extends RuntimeException {

    public TestDataCleanupForbiddenException(String message) {
        super(message);
    }
}
