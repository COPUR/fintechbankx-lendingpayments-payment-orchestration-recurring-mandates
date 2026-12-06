package com.enterprise.openfinance.runtime;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Twelve-Factor Spring Boot entrypoint for svc-pay-recurring-mandates.
 */
@SpringBootApplication(scanBasePackages = {
    "com.enterprise.openfinance.recurringpayments",
    "com.enterprise.openfinance.aisconsent",
    "com.enterprise.openfinance.definedschedule",
    "com.enterprise.openfinance.runtime"
})
@EntityScan({
    "com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity",
    "com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity",
    "com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity"
})
@EnableJpaRepositories({
    "com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository",
    "com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository",
    "com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository"
})
public class RecurringMandatesServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RecurringMandatesServiceApplication.class, args);
    }
}
