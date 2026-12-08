package io.disputeiq.dispute;

import static org.assertj.core.api.Assertions.assertThat;

import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "diq.service.environment=production")
@ActiveProfiles("test")
class TestDataCleanupNonLocalTest {

    @Autowired private TestRestTemplate restTemplate;

    @Test
    void forbidsQaTenantCleanupWhenEnvironmentIsNotLocal() {
        TenantId qaTenant = TenantId.of("33333333-3333-3333-3333-333333333333");
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, qaTenant.toString());

        ResponseEntity<ProblemDetail> response =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        new HttpEntity<>(headers),
                        ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getType())
                .isEqualTo(URI.create("https://disputeiq.io/errors/test-data-cleanup-forbidden"));
    }
}
