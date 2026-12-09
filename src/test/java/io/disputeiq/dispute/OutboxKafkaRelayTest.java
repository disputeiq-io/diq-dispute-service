package io.disputeiq.dispute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.disputeiq.dispute.application.DisputeCaseUseCase;
import io.disputeiq.dispute.application.FileDisputeCommand;
import io.disputeiq.dispute.application.OutboxDispatchTrigger;
import io.disputeiq.dispute.application.OutboxMessagePublisher;
import io.disputeiq.dispute.domain.DisputeCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import io.disputeiq.dispute.domain.DisputeState;
import io.disputeiq.dispute.domain.OutboxEventRecord;
import io.disputeiq.dispute.infrastructure.DisputeConfig;
import io.disputeiq.dispute.infrastructure.KafkaOutboxMessagePublisher;
import io.disputeiq.dispute.infrastructure.OutboxKafkaRelay;
import io.disputeiq.dispute.infrastructure.OutboxSchedulingConfig;
import io.disputeiq.dispute.infrastructure.TemplateConfig;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class OutboxKafkaRelayTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private static final TenantId TENANT_ONE = TenantId.of("11111111-1111-1111-1111-111111111111");
    private static final TenantId TENANT_TWO = TenantId.of("22222222-2222-2222-2222-222222222222");
    private static final TenantId TENANT_THREE =
            TenantId.of("33333333-3333-3333-3333-333333333333");

    @Test
    void useCaseTriggersOutboxDispatchOnNonReplayedFileAndTransitionOnly() throws Exception {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxDispatchTrigger trigger = mock(OutboxDispatchTrigger.class);
        DisputeCaseUseCase useCase =
                new DisputeCaseUseCase(repository, FIXED_CLOCK, "local", trigger);

        TenantId tenantId = TenantId.random();
        FileDisputeCommand command =
                new FileDisputeCommand(
                        "CN-OUTBOX-1",
                        "CARDNET_SYNTH",
                        "10.4-FRAUD",
                        25000L,
                        "USD",
                        "Acme Cloud",
                        "Unauthorized transaction.");

        when(repository.findByIdempotencyKey(tenantId, "idem-1")).thenReturn(Optional.empty());
        when(repository.save(any(DisputeCase.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DisputeCaseUseCase.FileDisputeOutcome outcome =
                TenantContext.callWith(tenantId, () -> useCase.file(command, "idem-1"));
        assertThat(outcome.replayed()).isFalse();
        verify(trigger, times(1)).onTenantEventsRecorded(tenantId);

        // Idempotent replay must NOT re-trigger outbox dispatch.
        when(repository.findByIdempotencyKey(tenantId, "idem-1"))
                .thenReturn(Optional.of(outcome.disputeCase()));
        DisputeCaseUseCase.FileDisputeOutcome replayed =
                TenantContext.callWith(tenantId, () -> useCase.file(command, "idem-1"));
        assertThat(replayed.replayed()).isTrue();
        verify(trigger, times(1)).onTenantEventsRecorded(tenantId);

        // State transition triggers outbox dispatch for the case's tenant.
        when(repository.findById(tenantId, outcome.disputeCase().id()))
                .thenReturn(Optional.of(outcome.disputeCase()));
        when(repository.updateState(any(DisputeCase.class), eq(DisputeState.FILED)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        DisputeCase transitioned =
                TenantContext.callWith(
                        tenantId,
                        () ->
                                useCase.transitionState(
                                        outcome.disputeCase().id(),
                                        DisputeState.EVIDENCE_COLLECTION));
        assertThat(transitioned.state()).isEqualTo(DisputeState.EVIDENCE_COLLECTION);
        verify(trigger, times(2)).onTenantEventsRecorded(tenantId);

        // Legacy 2-arg and 3-arg constructors remain compatible with no-op dispatch.
        DisputeCaseUseCase legacyUseCase = new DisputeCaseUseCase(repository, FIXED_CLOCK);
        DisputeCaseUseCase envUseCase = new DisputeCaseUseCase(repository, FIXED_CLOCK, "test");
        assertThat(legacyUseCase).isNotNull();
        assertThat(envUseCase).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void kafkaPublisherSendsProducerRecordWithCloudEventHeadersAndTimeout() throws Exception {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        CompletableFuture<SendResult<String, String>> future = mock(CompletableFuture.class);
        when(future.get(5L, TimeUnit.SECONDS)).thenReturn(mock(SendResult.class));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        KafkaOutboxMessagePublisher publisher = new KafkaOutboxMessagePublisher(kafkaTemplate);
        OutboxEventRecord event = sampleEvent(TENANT_ONE, "dispute.case.filed.v1");

        publisher.publish(event);

        ArgumentCaptor<ProducerRecord<String, String>> captor =
                ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        verify(future).get(5L, TimeUnit.SECONDS);

        ProducerRecord<String, String> record = captor.getValue();
        assertThat(record.topic()).isEqualTo("dispute.case.filed.v1");
        assertThat(record.partition()).isNull();
        assertThat(record.key()).isEqualTo(event.aggregateId());
        assertThat(record.value()).isEqualTo(event.payloadJson());
        assertThat(headerValue(record, "ce_id")).isEqualTo(event.id().toString());
        assertThat(headerValue(record, "ce_type")).isEqualTo(event.eventType());
        assertThat(headerValue(record, "ce_source")).isEqualTo("diq-dispute-service");
        assertThat(headerValue(record, "ce_tenantid")).isEqualTo(TENANT_ONE.toString());
        assertThat(headerValue(record, "ce_time")).isEqualTo(event.createdAt().toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void kafkaPublisherWrapsTimeoutAndExecutionFailureAndRestoresInterrupt() throws Exception {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        KafkaOutboxMessagePublisher publisher = new KafkaOutboxMessagePublisher(kafkaTemplate);
        OutboxEventRecord event = sampleEvent(TENANT_ONE, "dispute.case.filed.v1");

        CompletableFuture<SendResult<String, String>> timeoutFuture = mock(CompletableFuture.class);
        when(timeoutFuture.get(5L, TimeUnit.SECONDS)).thenThrow(new TimeoutException("timed out"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(timeoutFuture);
        assertThatThrownBy(() -> publisher.publish(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(event.id().toString());

        CompletableFuture<SendResult<String, String>> execFuture = mock(CompletableFuture.class);
        when(execFuture.get(5L, TimeUnit.SECONDS))
                .thenThrow(new ExecutionException("broker down", new RuntimeException("boom")));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(execFuture);
        assertThatThrownBy(() -> publisher.publish(event))
                .isInstanceOf(IllegalStateException.class);

        CompletableFuture<SendResult<String, String>> interruptedFuture =
                mock(CompletableFuture.class);
        when(interruptedFuture.get(5L, TimeUnit.SECONDS))
                .thenThrow(new InterruptedException("interrupted"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(interruptedFuture);
        try {
            assertThatThrownBy(() -> publisher.publish(event))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void relayFlushesPendingEventsInsideTenantContextAndRetriesFailedSendsOnSweep() {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxMessagePublisher publisher = mock(OutboxMessagePublisher.class);
        OutboxKafkaRelay relay = new OutboxKafkaRelay(repository, publisher, FIXED_CLOCK);

        assertThat(relay.knownTenants())
                .containsExactlyInAnyOrder(TENANT_ONE, TENANT_TWO, TENANT_THREE);

        TenantId dynamicTenant = TenantId.random();
        OutboxEventRecord event = sampleEvent(dynamicTenant, "dispute.case.filed.v1");

        when(repository.findPendingOutboxEvents(eq(dynamicTenant), anyInt()))
                .thenAnswer(
                        invocation -> {
                            assertThat(TenantContext.require()).isEqualTo(dynamicTenant);
                            return List.of(event);
                        });
        when(repository.findPendingOutboxEvents(eq(TENANT_ONE), anyInt())).thenReturn(List.of());
        when(repository.findPendingOutboxEvents(eq(TENANT_TWO), anyInt())).thenReturn(List.of());
        when(repository.findPendingOutboxEvents(eq(TENANT_THREE), anyInt())).thenReturn(List.of());

        // First flush fails during publish: event MUST stay PENDING (not marked).
        doThrow(new IllegalStateException("Kafka unavailable")).when(publisher).publish(event);
        int failedCount = relay.flushTenant(dynamicTenant);

        assertThat(failedCount).isZero();
        assertThat(relay.knownTenants()).contains(dynamicTenant);
        verify(repository, never()).markOutboxEventPublished(any(), any(), any());

        // Subsequent scheduled sweep retries and marks PUBLISHED inside TenantContext.
        doAnswer(
                        invocation -> {
                            assertThat(TenantContext.require()).isEqualTo(dynamicTenant);
                            return null;
                        })
                .when(publisher)
                .publish(event);

        relay.sweepPendingEvents();

        verify(repository, times(1)).markOutboxEventPublished(dynamicTenant, event.id(), FIXED_NOW);
    }

    @Test
    void flushTenantStopsOnFirstFailureToPreserveFifoOrder() {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxMessagePublisher publisher = mock(OutboxMessagePublisher.class);
        OutboxKafkaRelay relay = new OutboxKafkaRelay(repository, publisher, FIXED_CLOCK);

        TenantId tenant = TenantId.random();
        OutboxEventRecord first = sampleEvent(tenant, "dispute.case.filed.v1");
        OutboxEventRecord second = sampleEvent(tenant, "dispute.case.state-changed.v1");
        OutboxEventRecord third = sampleEvent(tenant, "dispute.case.state-changed.v1");

        when(repository.findPendingOutboxEvents(eq(tenant), anyInt()))
                .thenReturn(List.of(first, second, third));
        doThrow(new IllegalStateException("Kafka broker down")).when(publisher).publish(second);

        int published = relay.flushTenant(tenant);

        assertThat(published).isEqualTo(1);
        verify(publisher).publish(first);
        verify(repository).markOutboxEventPublished(tenant, first.id(), FIXED_NOW);
        verify(publisher).publish(second);
        verify(repository, never()).markOutboxEventPublished(tenant, second.id(), FIXED_NOW);
        verify(publisher, never()).publish(third);
        verify(repository, never()).markOutboxEventPublished(tenant, third.id(), FIXED_NOW);
    }

    @Test
    void flushTenantBreaksEarlyAndRestoresInterruptFlagWhenInterrupted() {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxMessagePublisher publisher = mock(OutboxMessagePublisher.class);
        OutboxKafkaRelay relay = new OutboxKafkaRelay(repository, publisher, FIXED_CLOCK);

        TenantId tenant = TenantId.random();
        OutboxEventRecord first = sampleEvent(tenant, "dispute.case.filed.v1");
        OutboxEventRecord second = sampleEvent(tenant, "dispute.case.state-changed.v1");

        when(repository.findPendingOutboxEvents(eq(tenant), anyInt()))
                .thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("Interrupted", new InterruptedException("stop")))
                .when(publisher)
                .publish(first);

        try {
            int published = relay.flushTenant(tenant);
            assertThat(published).isZero();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(publisher, never()).publish(second);
            verify(repository, never()).markOutboxEventPublished(any(), any(), any());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void onTenantEventsRecordedDispatchesAsyncOffCallerThreadAndRegistersTenantImmediately()
            throws Exception {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxMessagePublisher publisher = mock(OutboxMessagePublisher.class);
        OutboxKafkaRelay relay = new OutboxKafkaRelay(repository, publisher, FIXED_CLOCK);

        TenantId dynamicTenant = TenantId.random();
        OutboxEventRecord event = sampleEvent(dynamicTenant, "dispute.case.filed.v1");
        CountDownLatch publishStarted = new CountDownLatch(1);
        CountDownLatch allowPublish = new CountDownLatch(1);
        AtomicReference<Thread> publishThread = new AtomicReference<>();

        when(repository.findPendingOutboxEvents(eq(dynamicTenant), anyInt()))
                .thenReturn(List.of(event));
        doAnswer(
                        invocation -> {
                            publishThread.set(Thread.currentThread());
                            publishStarted.countDown();
                            assertThat(allowPublish.await(5, TimeUnit.SECONDS)).isTrue();
                            return null;
                        })
                .when(publisher)
                .publish(event);

        Thread callerThread = Thread.currentThread();
        relay.onTenantEventsRecorded(dynamicTenant);

        // Must return immediately without blocking caller while publisher waits on allowPublish.
        assertThat(relay.knownTenants()).contains(dynamicTenant);
        assertThat(publishStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(publishThread.get()).isNotNull().isNotSameAs(callerThread);
        assertThat(publishThread.get().isVirtual()).isTrue();
        verify(repository, never()).markOutboxEventPublished(any(), any(), any());

        allowPublish.countDown();
        verify(repository, timeout(5000))
                .markOutboxEventPublished(dynamicTenant, event.id(), FIXED_NOW);
    }

    @Test
    void concurrentFlushTenantCallsAreSerializedPerTenant() throws Exception {
        DisputeCaseRepository repository = mock(DisputeCaseRepository.class);
        OutboxMessagePublisher publisher = mock(OutboxMessagePublisher.class);
        OutboxKafkaRelay relay = new OutboxKafkaRelay(repository, publisher, FIXED_CLOCK);

        TenantId tenant = TenantId.random();
        OutboxEventRecord event = sampleEvent(tenant, "dispute.case.filed.v1");
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger concurrentExecutions = new AtomicInteger(0);
        AtomicInteger maxConcurrentExecutions = new AtomicInteger(0);
        AtomicInteger repoCalls = new AtomicInteger(0);

        when(repository.findPendingOutboxEvents(eq(tenant), anyInt()))
                .thenAnswer(
                        invocation -> {
                            int active = concurrentExecutions.incrementAndGet();
                            maxConcurrentExecutions.accumulateAndGet(active, Math::max);
                            if (repoCalls.getAndIncrement() == 0) {
                                return List.of(event);
                            }
                            return List.of();
                        });
        doAnswer(
                        invocation -> {
                            firstStarted.countDown();
                            assertThat(releaseFirst.await(5, TimeUnit.SECONDS)).isTrue();
                            return null;
                        })
                .when(publisher)
                .publish(event);
        doAnswer(
                        invocation -> {
                            concurrentExecutions.decrementAndGet();
                            return null;
                        })
                .when(repository)
                .markOutboxEventPublished(tenant, event.id(), FIXED_NOW);

        CompletableFuture<Integer> firstFlush =
                CompletableFuture.supplyAsync(() -> relay.flushTenant(tenant.value()));
        assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Integer> secondFlush =
                CompletableFuture.supplyAsync(() -> relay.flushTenant(tenant));

        // Second flush must wait on per-tenant lock before querying repository.
        Thread.sleep(75);
        assertThat(repoCalls.get()).isEqualTo(1);
        assertThat(secondFlush.isDone()).isFalse();

        releaseFirst.countDown();

        assertThat(firstFlush.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(secondFlush.get(5, TimeUnit.SECONDS)).isZero();
        assertThat(maxConcurrentExecutions.get()).isEqualTo(1);
        verify(publisher, times(1)).publish(event);
    }

    @Test
    @SuppressWarnings("unchecked")
    void conditionalBeansRegisterOnlyWhenKafkaEnabledPropertyIsTrue() {
        ApplicationContextRunner disabledRunner =
                new ApplicationContextRunner()
                        .withPropertyValues(
                                "spring.application.name=diq-dispute-service",
                                "diq.service.environment=test",
                                "diq.kafka.enabled=false")
                        .withBean(
                                TemplateConfig.ServiceProperties.class,
                                () -> new TemplateConfig.ServiceProperties("test"))
                        .withBean(
                                DisputeCaseRepository.class,
                                () -> mock(DisputeCaseRepository.class))
                        .withBean(KafkaTemplate.class, () -> mock(KafkaTemplate.class))
                        .withUserConfiguration(
                                TemplateConfig.class,
                                DisputeConfig.class,
                                KafkaOutboxMessagePublisher.class,
                                OutboxKafkaRelay.class,
                                OutboxSchedulingConfig.class);

        disabledRunner.run(
                context -> {
                    assertThat(context).doesNotHaveBean(KafkaOutboxMessagePublisher.class);
                    assertThat(context).doesNotHaveBean(OutboxKafkaRelay.class);
                    assertThat(context).doesNotHaveBean(OutboxSchedulingConfig.class);
                    assertThat(context).hasSingleBean(DisputeCaseUseCase.class);
                });

        ApplicationContextRunner enabledRunner =
                new ApplicationContextRunner()
                        .withPropertyValues(
                                "spring.application.name=diq-dispute-service",
                                "diq.service.environment=local",
                                "diq.kafka.enabled=true")
                        .withBean(
                                TemplateConfig.ServiceProperties.class,
                                () -> new TemplateConfig.ServiceProperties("test"))
                        .withBean(
                                DisputeCaseRepository.class,
                                () -> mock(DisputeCaseRepository.class))
                        .withBean(KafkaTemplate.class, () -> mock(KafkaTemplate.class))
                        .withUserConfiguration(
                                TemplateConfig.class,
                                DisputeConfig.class,
                                KafkaOutboxMessagePublisher.class,
                                OutboxKafkaRelay.class,
                                OutboxSchedulingConfig.class);

        enabledRunner.run(
                context -> {
                    assertThat(context).hasSingleBean(KafkaOutboxMessagePublisher.class);
                    assertThat(context).hasSingleBean(OutboxKafkaRelay.class);
                    assertThat(context).hasSingleBean(OutboxSchedulingConfig.class);
                    assertThat(context).hasSingleBean(DisputeCaseUseCase.class);
                });
    }

    private static OutboxEventRecord sampleEvent(TenantId tenantId, String topic) {
        return new OutboxEventRecord(
                UUID.randomUUID(),
                tenantId,
                "DISPUTE_CASE",
                UUID.randomUUID().toString(),
                topic,
                topic,
                "{\"event\":\"sample\"}",
                "PENDING",
                FIXED_NOW,
                null);
    }

    private static String headerValue(ProducerRecord<String, String> record, String key) {
        Header header = record.headers().lastHeader(key);
        assertThat(header).as("Expected header %s", key).isNotNull();
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
