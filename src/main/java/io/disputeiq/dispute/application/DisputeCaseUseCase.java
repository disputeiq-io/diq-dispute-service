package io.disputeiq.dispute.application;

import io.disputeiq.dispute.domain.CaseEventRecord;
import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeCursor;
import io.disputeiq.dispute.domain.DisputePage;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Application service for filing, inspecting, and transitioning tenant-scoped disputes. */
public class DisputeCaseUseCase {

    private static final int DEFAULT_PAGE_LIMIT = 25;
    private static final int MAX_PAGE_LIMIT = 100;

    private final DisputeCaseRepository repository;
    private final Clock clock;

    public DisputeCaseUseCase(DisputeCaseRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public FileDisputeOutcome file(FileDisputeCommand command, String idempotencyKey) {
        Objects.requireNonNull(command, "command must not be null");
        TenantId tenantId = TenantContext.require();
        String effectiveKey =
                (idempotencyKey == null || idempotencyKey.isBlank())
                        ? command.externalReference().strip()
                        : idempotencyKey.strip();

        Optional<DisputeCase> existing = repository.findByIdempotencyKey(tenantId, effectiveKey);
        if (existing.isPresent()) {
            DisputeCase found = existing.get();
            if (!matchesCommand(found, command)) {
                throw new IdempotencyConflictException(effectiveKey);
            }
            return new FileDisputeOutcome(found, true);
        }

        DisputeCase disputeCase =
                DisputeCase.fileNew(
                        tenantId,
                        effectiveKey,
                        command.externalReference(),
                        command.cardNetwork(),
                        command.reasonCode(),
                        command.amountCents(),
                        command.currency(),
                        command.merchantName(),
                        command.cardholderClaim(),
                        clock.instant());
        return new FileDisputeOutcome(repository.save(disputeCase), false);
    }

    public List<DisputeCase> listForCurrentTenant() {
        return repository.findByTenantId(TenantContext.require());
    }

    public DisputePage listPageForCurrentTenant(
            String cursor, Integer limit, String state, String query) {
        TenantId tenantId = TenantContext.require();
        int effectiveLimit = limit == null ? DEFAULT_PAGE_LIMIT : limit;
        if (effectiveLimit < 1 || effectiveLimit > MAX_PAGE_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
        DisputeState stateFilter = parseStateFilter(state);
        DisputeCursor decodedCursor =
                (cursor == null || cursor.isBlank()) ? null : DisputeCursor.decode(cursor);
        String normalizedQuery = (query == null || query.isBlank()) ? null : query.strip();
        return repository.findPage(
                tenantId, stateFilter, normalizedQuery, decodedCursor, effectiveLimit);
    }

    private static DisputeState parseStateFilter(String state) {
        if (state == null || state.isBlank()) {
            return null;
        }
        String normalized = state.strip().toUpperCase(Locale.ROOT);
        if ("ALL".equals(normalized)) {
            return null;
        }
        return DisputeState.valueOf(normalized);
    }

    public DisputeCase getById(UUID caseId) {
        Objects.requireNonNull(caseId, "caseId must not be null");
        TenantId tenantId = TenantContext.require();
        return repository
                .findById(tenantId, caseId)
                .orElseThrow(() -> new DisputeNotFoundException(caseId));
    }

    public DisputeCase transitionState(UUID caseId, DisputeState targetState) {
        Objects.requireNonNull(targetState, "targetState must not be null");
        DisputeCase current = getById(caseId);
        DisputeCase updated = current.transitionTo(targetState);
        return repository.updateState(updated, current.state());
    }

    public List<CaseEventRecord> listEventsForCase(UUID caseId) {
        DisputeCase existing = getById(caseId);
        return repository.findEventsByCaseId(existing.tenantId(), existing.id());
    }

    private static boolean matchesCommand(DisputeCase existing, FileDisputeCommand command) {
        return existing.externalReference().equals(command.externalReference().strip())
                && existing.cardNetwork().equals(command.cardNetwork().strip())
                && existing.reasonCode().equals(command.reasonCode().strip())
                && existing.amountCents() == command.amountCents()
                && existing.currency().equals(command.currency().strip())
                && existing.merchantName().equals(command.merchantName().strip())
                && existing.cardholderClaim().equals(command.cardholderClaim().strip());
    }

    /** Result of filing a dispute, indicating whether an existing record was replayed. */
    public record FileDisputeOutcome(DisputeCase disputeCase, boolean replayed) {}
}
