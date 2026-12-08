package io.disputeiq.dispute.infrastructure;

import io.disputeiq.dispute.application.DisputeCaseUseCase;
import io.disputeiq.dispute.domain.DisputeCaseRepository;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Infrastructure wiring for dispute domain use cases. */
@Configuration
public class DisputeConfig {

    @Bean
    public DisputeCaseUseCase disputeCaseUseCase(
            DisputeCaseRepository repository,
            Clock clock,
            TemplateConfig.ServiceProperties serviceProperties) {
        return new DisputeCaseUseCase(repository, clock, serviceProperties.environment());
    }
}
