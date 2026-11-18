package io.disputeiq.dispute.application;

import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

/** Application service for filing and listing tenant-scoped disputes. */
public class DisputeCaseUseCase {

    private final DisputeCaseRepository repository;
    private final Clock clock;

    public DisputeCaseUseCase(DisputeCaseRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public DisputeCase file(FileDisputeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TenantId tenantId = TenantContext.require();
        DisputeCase disputeCase =
                DisputeCase.fileNew(
                        tenantId,
                        command.externalReference(),
                        command.cardNetwork(),
                        command.reasonCode(),
                        command.amountCents(),
                        command.currency(),
                        command.merchantName(),
                        command.cardholderClaim(),
                        clock.instant());
        return repository.save(disputeCase);
    }

    public List<DisputeCase> listForCurrentTenant() {
        TenantId tenantId = TenantContext.require();
        return repository.findByTenantId(tenantId);
    }
}
