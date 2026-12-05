package com.enterprise.openfinance.acceptance;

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
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Acceptance Spring Boot host wiring real recurringpayments persistence, Redis cache/locks,
 * Kafka outbox publisher, and cryptographic RSA OAuth2 verification.
 */
@SpringBootApplication(scanBasePackages = {
    "com.enterprise.openfinance.recurringpayments",
    "com.enterprise.openfinance.acceptance"
})
@EntityScan("com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity")
@EnableJpaRepositories("com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository")
public class OpfAcceptanceApplication {

    @Bean
    public RuntimeRsaKeyring acceptanceRsaKeyring() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();
        return new RuntimeRsaKeyring((RSAPublicKey) kp.getPublic(), (RSAPrivateKey) kp.getPrivate());
    }

    @Bean
    public JwtDecoder acceptanceJwtDecoder(RuntimeRsaKeyring keyring) {
        return NimbusJwtDecoder.withPublicKey(keyring.publicKey())
            .signatureAlgorithm(SignatureAlgorithm.RS256)
            .build();
    }

    @Bean
    public SecurityFilterChain acceptanceSecurityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        BearerTokenResolver bearerOrDpop = request -> {
            String auth = request.getHeader("Authorization");
            if (auth == null || auth.isBlank()) {
                return null;
            }
            if (auth.startsWith("DPoP ")) {
                String tok = auth.substring("DPoP ".length()).trim();
                return tok.isEmpty() ? null : tok;
            }
            if (auth.startsWith("Bearer ")) {
                String tok = auth.substring("Bearer ".length()).trim();
                return tok.isEmpty() ? null : tok;
            }
            return null;
        };

        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .requestMatchers("/open-finance/v1/vrp/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(oauth2 -> oauth2
                .bearerTokenResolver(bearerOrDpop)
                .jwt(jwt -> jwt.decoder(jwtDecoder)))
            .build();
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

        public String issueJwt(String subject, String scope) {
            try {
                Instant now = Instant.now();
                JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(subject)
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
