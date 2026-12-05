package com.enterprise.openfinance.definedschedule;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = "com.enterprise.openfinance.definedschedule")
@EntityScan("com.enterprise.openfinance.definedschedule.infrastructure.persistence.entity")
@EnableJpaRepositories("com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository")
public class DefinedScheduleTestApplication {
}
