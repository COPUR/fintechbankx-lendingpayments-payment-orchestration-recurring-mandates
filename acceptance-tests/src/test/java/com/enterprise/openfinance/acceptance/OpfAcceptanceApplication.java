package com.enterprise.openfinance.acceptance;

import com.enterprise.openfinance.definedschedule.domain.port.out.ScheduleBusinessDatePort;
import com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Acceptance Spring Boot host wiring real recurringpayments persistence, Redis cache/locks,
 * Kafka outbox publisher, and the production RuntimeSecurityConfiguration DPoP/JWT chain.
 */
@SpringBootApplication(scanBasePackages = {
    "com.enterprise.openfinance.recurringpayments",
    "com.enterprise.openfinance.aisconsent",
    "com.enterprise.openfinance.definedschedule",
    "com.enterprise.openfinance.runtime.dashboard",
    "com.enterprise.openfinance.acceptance"
})
@Import(RuntimeSecurityConfiguration.class)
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
public class OpfAcceptanceApplication {

    private static final String ACCEPTANCE_ISSUER = "https://opf-acceptance.local";
    private static final String ACCEPTANCE_AUDIENCE = "open-finance-vrp";

    @Bean
    public RuntimeRsaKeyring acceptanceRsaKeyring() {
        return AcceptanceUiAndOidcHarness.sharedKeyring();
    }

    @Bean
    public ApplicationListener<WebServerInitializedEvent> acceptanceUiPortListener() {
        return event -> AcceptanceUiAndOidcHarness.setApiPort(event.getWebServer().getPort());
    }

    @Bean
    @Primary
    public JwtDecoder acceptanceJwtDecoder(RuntimeRsaKeyring keyring) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keyring.publicKey())
            .signatureAlgorithm(SignatureAlgorithm.RS256)
            .build();
        decoder.setJwtValidator(RuntimeSecurityConfiguration.buildTokenValidator(ACCEPTANCE_ISSUER, ACCEPTANCE_AUDIENCE));
        return decoder;
    }

    @Bean
    public ScheduleBusinessDatePort acceptanceScheduleDatePort() {
        return clock -> {
            LocalDate override = OpfScenarioState.currentAcceptanceScheduleDate();
            return override != null ? override : LocalDate.ofInstant(Instant.now(clock), ZoneOffset.UTC);
        };
    }

    public static final class RuntimeRsaKeyring {
        private final RSAPublicKey publicKey;
        private final RSAPrivateKey privateKey;

        public RuntimeRsaKeyring(RSAPublicKey publicKey, RSAPrivateKey privateKey) {
            this.publicKey = publicKey;
            this.privateKey = privateKey;
        }

        public RSAPublicKey publicKey() {
            return publicKey;
        }

        public RSAPrivateKey privateKey() {
            return privateKey;
        }

        public String issueJwt(String subject, String scope) {
            try {
                Instant now = Instant.now();
                JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ACCEPTANCE_ISSUER)
                    .audience(ACCEPTANCE_AUDIENCE)
                    .subject(subject)
                    .claim("client_id", subject)
                    .claim("tpp_id", subject)
                    .claim("scope", scope)
                    .claim("roles", List.of("ROLE_PARTICIPANT"))
                    .claim("cnf", Map.of("jkt", VrpConsentBuilder.dpopJwkThumbprint()))
                    .issueTime(Date.from(now))
                    .notBeforeTime(Date.from(now.minusSeconds(5)))
                    .expirationTime(Date.from(now.plusSeconds(600)))
                    .build();
                SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("opf-acc-rsa-1").build(),
                    claims
                );
                jwt.sign(new RSASSASigner(privateKey));
                return jwt.serialize();
            } catch (Exception ex) {
                throw new IllegalStateException("Unable to sign acceptance test JWT", ex);
            }
        }
    }
}
