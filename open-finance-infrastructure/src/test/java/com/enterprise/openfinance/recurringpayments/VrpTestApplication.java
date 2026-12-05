package com.enterprise.openfinance.recurringpayments;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = "com.enterprise.openfinance.recurringpayments")
@EntityScan("com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity")
@EnableJpaRepositories("com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository")
public class VrpTestApplication {
}
