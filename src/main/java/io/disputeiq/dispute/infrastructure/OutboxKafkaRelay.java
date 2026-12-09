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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tenant-scoped transactional outbox relay that publishes pending dispute events to Kafka inside
 * {@link TenantContext} and PostgreSQL RLS scope.
 */
@Component
@ConditionalOnProperty(name = "diq.kafka.enabled", havingValue = "true")
public class OutboxKafkaRelay implements OutboxDispatchTrigger, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaRelay.class);
    private static final int BATCH_SIZE = 100;

    private final DisputeCaseRepository repository;
    private final OutboxMessagePublisher publisher;
    private final Clock clock;
    private final Set<TenantId> knownTenants = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, ReentrantLock> tenantLocks = new ConcurrentHashMap<>();
    private final ExecutorService dispatchExecutor = Executors.newVirtualThreadPerTaskExecutor();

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
        try {
            dispatchExecutor.execute(() -> flushTenantSafely(tenantId));
        } catch (RejectedExecutionException ex) {
            log.debug(
                    "Skipped async outbox dispatch for tenant {} during executor shutdown",
                    tenantId,
                    ex);
        }
    }

    @Scheduled(fixedDelayString = "${diq.kafka.relay-interval-ms:5000}")
    public void sweepPendingEvents() {
        for (TenantId tenantId : knownTenants) {
            flushTenantSafely(tenantId);
        }
    }

    public int flushTenant(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return flushTenant(new TenantId(tenantId));
    }

    public int flushTenant(TenantId tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        knownTenants.add(tenantId);
        ReentrantLock lock =
                tenantLocks.computeIfAbsent(tenantId.value(), ignored -> new ReentrantLock());
        lock.lock();
        try {
            AtomicInteger publishedCount = new AtomicInteger();
            TenantContext.runWith(
                    tenantId,
                    () -> {
                        List<OutboxEventRecord> pending =
                                repository.findPendingOutboxEvents(tenantId, BATCH_SIZE);
                        for (OutboxEventRecord event : pending) {
                            if (Thread.currentThread().isInterrupted()
                                    || !publishSingleEvent(tenantId, event, publishedCount)) {
                                break;
                            }
                        }
                    });
            return publishedCount.get();
        } finally {
            lock.unlock();
        }
    }

    public Set<TenantId> knownTenants() {
        return Set.copyOf(knownTenants);
    }

    @Override
    public void destroy() {
        dispatchExecutor.shutdown();
    }

    private void flushTenantSafely(TenantId tenantId) {
        try {
            flushTenant(tenantId);
        } catch (RuntimeException ex) {
            log.warn("Outbox flush failed for tenant {}", tenantId, ex);
        }
    }

    private boolean publishSingleEvent(
            TenantId tenantId, OutboxEventRecord event, AtomicInteger publishedCount) {
        try {
            publisher.publish(event);
            repository.markOutboxEventPublished(tenantId, event.id(), clock.instant());
            publishedCount.incrementAndGet();
            return true;
        } catch (RuntimeException ex) {
            if (hasInterruptedCause(ex)) {
                Thread.currentThread().interrupt();
            }
            log.warn(
                    "Failed to publish outbox event {} for tenant {} to topic {}",
                    event.id(),
                    tenantId,
                    event.topic(),
                    ex);
            return false;
        }
    }

    private static boolean hasInterruptedCause(Throwable ex) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof InterruptedException) {
                return true;
            }
        }
        return false;
    }
}
