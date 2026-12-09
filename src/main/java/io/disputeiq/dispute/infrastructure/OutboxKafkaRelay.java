package io.disputeiq.dispute.infrastructure;

import io.disputeiq.dispute.application.OutboxDispatchTrigger;
import io.disputeiq.dispute.application.OutboxMessagePublisher;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.OutboxEventRecord;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tenant-scoped transactional outbox relay that publishes pending dispute events to Kafka inside
 * {@link TenantContext} and PostgreSQL RLS scope.
 */
@Component
@ConditionalOnProperty(name = "diq.kafka.enabled", havingValue = "true")
public class OutboxKafkaRelay implements OutboxDispatchTrigger {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaRelay.class);
    private static final int BATCH_SIZE = 100;

    private final DisputeCaseRepository repository;
    private final OutboxMessagePublisher publisher;
    private final Clock clock;
    private final Set<TenantId> knownTenants = ConcurrentHashMap.newKeySet();

    public OutboxKafkaRelay(
            DisputeCaseRepository repository, OutboxMessagePublisher publisher, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        knownTenants.add(TenantId.of("11111111-1111-1111-1111-111111111111"));
        knownTenants.add(TenantId.of("22222222-2222-2222-2222-222222222222"));
        knownTenants.add(TenantId.of("33333333-3333-3333-3333-333333333333"));
    }

    @Override
    public void onTenantEventsRecorded(TenantId tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        knownTenants.add(tenantId);
        flushTenant(tenantId);
    }

    @Scheduled(fixedDelayString = "${diq.kafka.relay-interval-ms:5000}")
    public void sweepPendingEvents() {
        for (TenantId tenantId : knownTenants) {
            try {
                flushTenant(tenantId);
            } catch (RuntimeException ex) {
                log.warn("Outbox sweep failed for tenant {}", tenantId, ex);
            }
        }
    }

    public int flushTenant(TenantId tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        knownTenants.add(tenantId);
        AtomicInteger publishedCount = new AtomicInteger();
        TenantContext.runWith(
                tenantId,
                () -> {
                    List<OutboxEventRecord> pending =
                            repository.findPendingOutboxEvents(tenantId, BATCH_SIZE);
                    for (OutboxEventRecord event : pending) {
                        publishSingleEvent(tenantId, event, publishedCount);
                    }
                });
        return publishedCount.get();
    }

    public Set<TenantId> knownTenants() {
        return Set.copyOf(knownTenants);
    }

    private void publishSingleEvent(
            TenantId tenantId, OutboxEventRecord event, AtomicInteger publishedCount) {
        try {
            publisher.publish(event);
            repository.markOutboxEventPublished(tenantId, event.id(), clock.instant());
            publishedCount.incrementAndGet();
        } catch (RuntimeException ex) {
            log.warn(
                    "Failed to publish outbox event {} for tenant {} to topic {}",
                    event.id(),
                    tenantId,
                    event.topic(),
                    ex);
        }
    }
}
