package io.disputeiq.dispute.application;

import io.disputeiq.dispute.domain.OutboxEventRecord;

/** Application port for publishing persisted outbox events to an external message broker. */
public interface OutboxMessagePublisher {

    void publish(OutboxEventRecord event);
}
