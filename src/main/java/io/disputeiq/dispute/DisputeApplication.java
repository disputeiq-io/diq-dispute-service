package io.disputeiq.dispute;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DisputeApplication {

    public static void main(String[] args) {
        SpringApplication.run(DisputeApplication.class, args);
    }
}
