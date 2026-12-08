package io.disputeiq.dispute.api;

import io.disputeiq.dispute.application.DisputeNotFoundException;
import io.disputeiq.dispute.application.IdempotencyConflictException;
import io.disputeiq.dispute.application.TestDataCleanupForbiddenException;
import io.disputeiq.dispute.domain.InvalidDisputeTransitionException;
import io.disputeiq.platform.tenancy.MissingTenantException;
import java.net.URI;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps domain, validation, and tenancy exceptions to RFC 9457 {@code application/problem+json}. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(MissingTenantException.class)
    public ProblemDetail handleMissingTenant(MissingTenantException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/missing-tenant"));
        problem.setTitle("Missing Tenant Context");
        return problem;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/invalid-argument"));
        problem.setTitle("Invalid Dispute Request");
        return problem;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST, "Request validation failed");
        problem.setType(URI.create("https://disputeiq.io/errors/validation-failed"));
        problem.setTitle("Validation Failed");
        return problem;
    }

    @ExceptionHandler(DisputeNotFoundException.class)
    public ProblemDetail handleNotFound(DisputeNotFoundException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/dispute-not-found"));
        problem.setTitle("Dispute Not Found");
        return problem;
    }

    @ExceptionHandler(InvalidDisputeTransitionException.class)
    public ProblemDetail handleInvalidTransition(InvalidDisputeTransitionException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/invalid-dispute-transition"));
        problem.setTitle("Invalid Dispute Transition");
        return problem;
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ProblemDetail handleDuplicate(DuplicateKeyException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.CONFLICT, "Dispute already exists for tenant externalReference");
        problem.setType(URI.create("https://disputeiq.io/errors/duplicate-dispute"));
        problem.setTitle("Duplicate Dispute Reference");
        return problem;
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ProblemDetail handleIdempotencyConflict(IdempotencyConflictException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/idempotency-mismatch"));
        problem.setTitle("Idempotency Key Payload Mismatch");
        return problem;
    }

    @ExceptionHandler(TestDataCleanupForbiddenException.class)
    public ProblemDetail handleTestDataCleanupForbidden(TestDataCleanupForbiddenException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/test-data-cleanup-forbidden"));
        problem.setTitle("Test Data Cleanup Forbidden");
        return problem;
    }
}
