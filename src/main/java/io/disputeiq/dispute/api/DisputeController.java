package io.disputeiq.dispute.api;

import io.disputeiq.dispute.application.DisputeCaseUseCase;
import io.disputeiq.dispute.application.FileDisputeCommand;
import io.disputeiq.dispute.domain.DisputeAnalytics;
import io.disputeiq.dispute.domain.DisputePage;
import io.disputeiq.platform.web.CorrelationHeaders;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** REST endpoints for tenant-scoped dispute cases and lifecycle state transitions. */
@RestController
@RequestMapping("/api/v1/disputes")
public class DisputeController {

    private final DisputeCaseUseCase disputeCaseUseCase;

    public DisputeController(DisputeCaseUseCase disputeCaseUseCase) {
        this.disputeCaseUseCase = disputeCaseUseCase;
    }

    @PostMapping
    public ResponseEntity<DisputeResponse> fileDispute(
            @Valid @RequestBody CreateDisputeRequest request,
            @RequestHeader(value = CorrelationHeaders.IDEMPOTENCY_KEY, required = false)
                    String idempotencyKey) {
        FileDisputeCommand command =
                new FileDisputeCommand(
                        request.externalReference(),
                        request.cardNetwork(),
                        request.reasonCode(),
                        request.amountCents(),
                        request.currency(),
                        request.merchantName(),
                        request.cardholderClaim());
        DisputeCaseUseCase.FileDisputeOutcome outcome =
                disputeCaseUseCase.file(command, idempotencyKey);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(
                        CorrelationHeaders.IDEMPOTENT_REPLAYED,
                        Boolean.toString(outcome.replayed()))
                .body(DisputeResponse.fromDomain(outcome.disputeCase()));
    }

    @GetMapping
    public DisputeListResponse listDisputes(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String q) {
        DisputePage page = disputeCaseUseCase.listPageForCurrentTenant(cursor, limit, state, q);
        List<DisputeResponse> items =
                page.items().stream().map(DisputeResponse::fromDomain).toList();
        return new DisputeListResponse(items, page.nextCursor(), page.hasMore(), page.totalCount());
    }

    @GetMapping("/analytics")
    public DisputeAnalytics getAnalytics() {
        return disputeCaseUseCase.getAnalyticsForCurrentTenant();
    }

    @GetMapping("/{caseId}")
    public DisputeResponse getDispute(@PathVariable UUID caseId) {
        return DisputeResponse.fromDomain(disputeCaseUseCase.getById(caseId));
    }

    @PatchMapping("/{caseId}/state")
    public DisputeResponse transitionState(
            @PathVariable UUID caseId, @Valid @RequestBody TransitionStateRequest request) {
        return DisputeResponse.fromDomain(
                disputeCaseUseCase.transitionState(caseId, request.targetState()));
    }

    @PostMapping("/bulk-transition")
    public BulkTransitionResponse bulkTransition(
            @Valid @RequestBody BulkTransitionRequest request) {
        DisputeCaseUseCase.BulkTransitionOutcome outcome =
                disputeCaseUseCase.bulkTransition(request.caseIds(), request.targetState());
        List<BulkTransitionResponse.FailedTransition> failed =
                outcome.failed().stream()
                        .map(
                                item ->
                                        new BulkTransitionResponse.FailedTransition(
                                                item.caseId(), item.reason()))
                        .toList();
        return new BulkTransitionResponse(outcome.succeeded(), failed);
    }

    @GetMapping("/{caseId}/events")
    public CaseEventListResponse listCaseEvents(@PathVariable UUID caseId) {
        List<CaseEventListResponse.CaseEventResponse> events =
                disputeCaseUseCase.listEventsForCase(caseId).stream()
                        .map(CaseEventListResponse.CaseEventResponse::fromDomain)
                        .toList();
        return new CaseEventListResponse(caseId, events);
    }

    @DeleteMapping("/test-data")
    public TestDataCleanupResponse deleteTestData() {
        var result = disputeCaseUseCase.deleteQaTenantTestData();
        return new TestDataCleanupResponse(result.deletedCases(), result.deletedEvents());
    }
}
