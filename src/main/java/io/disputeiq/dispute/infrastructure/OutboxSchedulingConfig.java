package io.disputeiq.dispute.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables Spring scheduling only when the Kafka transactional outbox relay is active. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "diq.kafka.enabled", havingValue = "true")
public class OutboxSchedulingConfig {}
