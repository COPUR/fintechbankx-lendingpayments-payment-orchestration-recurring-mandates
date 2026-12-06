package com.enterprise.openfinance.aisconsent;

import com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration;
import java.time.Clock;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootConfiguration
@EnableAutoConfiguration
@ComponentScan("com.enterprise.openfinance.aisconsent")
@Import(RuntimeSecurityConfiguration.class)
@EntityScan("com.enterprise.openfinance.aisconsent.infrastructure.persistence.entity")
@EnableJpaRepositories("com.enterprise.openfinance.aisconsent.infrastructure.persistence.repository")
public class AisTestApplication {

    @Bean
    public Clock testClock() {
        return Clock.systemUTC();
    }
}
