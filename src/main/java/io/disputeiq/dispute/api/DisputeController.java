package io.disputeiq.dispute.api;

import io.disputeiq.dispute.application.DisputeCaseUseCase;
import io.disputeiq.dispute.application.FileDisputeCommand;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REST endpoints for tenant-scoped dispute cases. */
@RestController
@RequestMapping("/api/v1/disputes")
public class DisputeController {

    private final DisputeCaseUseCase disputeCaseUseCase;

    public DisputeController(DisputeCaseUseCase disputeCaseUseCase) {
        this.disputeCaseUseCase = disputeCaseUseCase;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DisputeResponse fileDispute(@Valid @RequestBody CreateDisputeRequest request) {
        FileDisputeCommand command =
                new FileDisputeCommand(
                        request.externalReference(),
                        request.cardNetwork(),
                        request.reasonCode(),
                        request.amountCents(),
                        request.currency(),
                        request.merchantName(),
                        request.cardholderClaim());
        return DisputeResponse.fromDomain(disputeCaseUseCase.file(command));
    }

    @GetMapping
    public DisputeListResponse listDisputes() {
        List<DisputeResponse> items =
                disputeCaseUseCase.listForCurrentTenant().stream()
                        .map(DisputeResponse::fromDomain)
                        .toList();
        return new DisputeListResponse(items);
    }
}
