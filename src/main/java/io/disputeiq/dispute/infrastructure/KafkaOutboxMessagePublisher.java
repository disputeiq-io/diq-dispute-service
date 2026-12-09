package io.disputeiq.dispute.infrastructure;

import io.disputeiq.dispute.application.OutboxMessagePublisher;
import io.disputeiq.dispute.domain.OutboxEventRecord;
import io.disputeiq.events.v1.CloudEventHeaders;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Publishes transactional outbox events to Kafka with CloudEvents 1.0 headers. */
@Component
@ConditionalOnProperty(name = "diq.kafka.enabled", havingValue = "true")
public class KafkaOutboxMessagePublisher implements OutboxMessagePublisher {

    private static final String SOURCE = "diq-dispute-service";
    private static final String CE_TENANT_ID = "ce_tenantid";
    private static final long PUBLISH_TIMEOUT_SECONDS = 5L;

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaOutboxMessagePublisher(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate =
                Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
    }

    @Override
    public void publish(OutboxEventRecord event) {
        Objects.requireNonNull(event, "event must not be null");
        RecordHeaders headers = new RecordHeaders();
        addHeader(headers, CloudEventHeaders.CE_SPECVERSION, CloudEventHeaders.SPECVERSION_1_0);
        addHeader(headers, CloudEventHeaders.CE_ID, event.id().toString());
        addHeader(headers, CloudEventHeaders.CE_TYPE, event.eventType());
        addHeader(headers, CloudEventHeaders.CE_SOURCE, SOURCE);
        addHeader(headers, CE_TENANT_ID, event.tenantId().toString());
        addHeader(headers, CloudEventHeaders.CE_TIME, event.createdAt().toString());
        addHeader(headers, CloudEventHeaders.CE_DATACONTENTTYPE, "application/json");

        ProducerRecord<String, String> record =
                new ProducerRecord<>(
                        event.topic(), null, event.aggregateId(), event.payloadJson(), headers);
        try {
            kafkaTemplate.send(record).get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while publishing outbox event " + event.id(), ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException(
                    "Failed to publish outbox event " + event.id() + " to topic " + event.topic(),
                    ex);
        }
    }

    private static void addHeader(RecordHeaders headers, String key, String value) {
        headers.add(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
