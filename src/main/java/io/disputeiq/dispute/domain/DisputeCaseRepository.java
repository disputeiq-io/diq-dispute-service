package io.disputeiq.dispute.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for tenant-scoped dispute cases. */
public interface DisputeCaseRepository {

    DisputeCase save(DisputeCase disputeCase);

    List<DisputeCase> findByTenantId(TenantId tenantId);

    DisputePage findPage(
            TenantId tenantId,
            DisputeState stateFilter,
            String searchQuery,
            DisputeCursor cursor,
            int limit);

    Optional<DisputeCase> findById(TenantId tenantId, UUID id);

    Optional<DisputeCase> findByIdempotencyKey(TenantId tenantId, String idempotencyKey);

    DisputeCase updateState(DisputeCase disputeCase, DisputeState previousState);

    List<CaseEventRecord> findEventsByCaseId(TenantId tenantId, UUID caseId);

    TestDataCleanupResult deleteAllForTenant(TenantId tenantId);
}
