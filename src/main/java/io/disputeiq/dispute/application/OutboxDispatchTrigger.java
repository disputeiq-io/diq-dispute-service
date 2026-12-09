package io.disputeiq.dispute.application;

import io.disputeiq.platform.tenancy.TenantId;

/** Trigger invoked after tenant outbox events are persisted to accelerate relay dispatch. */
@FunctionalInterface
public interface OutboxDispatchTrigger {

    void onTenantEventsRecorded(TenantId tenantId);

    static OutboxDispatchTrigger noOp() {
        return tenantId -> {};
    }
}
