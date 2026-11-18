package io.disputeiq.dispute.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.util.List;

/** Persistence port for tenant-scoped dispute cases. */
public interface DisputeCaseRepository {

    DisputeCase save(DisputeCase disputeCase);

    List<DisputeCase> findByTenantId(TenantId tenantId);
}
