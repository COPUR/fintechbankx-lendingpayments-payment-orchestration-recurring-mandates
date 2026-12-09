package com.enterprise.openfinance.acceptance;

import io.cucumber.spring.CucumberContextConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Cucumber-Spring context binding the OPF acceptance Boot host to Testcontainers.
 */
@CucumberContextConfiguration
@SpringBootTest(
    classes = OpfAcceptanceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "management.endpoints.web.exposure.include=health,info",
        "openfinance.recurringpayments.storage-mode=postgres-redis",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
    }
)
public class OpfAcceptanceSpringConfig {

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        OpfTestcontainersEnvironment.registerProperties(registry);
        AcceptanceUiAndOidcHarness.ensureStartedAndRegisterProperties(registry);
    }
}
