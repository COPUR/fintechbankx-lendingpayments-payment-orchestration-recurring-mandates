package com.enterprise.openfinance.definedschedule.infrastructure.security;

import com.enterprise.openfinance.definedschedule.domain.model.DefinedScheduleOutboxEvent;
import com.enterprise.openfinance.definedschedule.infrastructure.messaging.KafkaOutboxBrokerPublisher;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class Rfc9449DpopValidatorTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    void shouldRejectAlgorithmConfusionTamperedSignaturesAndBadBindings() throws Exception {
        Rfc9449DpopValidator validator = new Rfc9449DpopValidator(Clock.fixed(NOW, ZoneOffset.UTC));
        ECKey ecKey = new ECKeyGenerator(Curve.P_256).keyID("ec-1").generate();
        ECKey otherKey = new ECKeyGenerator(Curve.P_256).keyID("ec-2").generate();
        String tokenValue = "sample.access.token";
        String jkt = ecKey.toPublicJWK().computeThumbprint().toString();
        Jwt jwt = Jwt.withTokenValue(tokenValue)
                .header("alg", "RS256")
                .claim("sub", "tpp-1")
                .claim("cnf", Map.of("jkt", jkt))
                .build();

        assertThatThrownBy(() -> validator.validate(" ", tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class);
        assertThatThrownBy(() -> validator.validate("not-a-jwt", tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class);

        // Reject symmetric HS256 (CWE-347)
        byte[] hmacBytes = new byte[32];
        new SecureRandom().nextBytes(hmacBytes);
        SignedJWT hsJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).type(new JOSEObjectType("dpop+jwt")).jwk(ecKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j1").claim("htm", "POST").claim("htu", "https://api/x")
                        .claim("ath", Rfc9449DpopValidator.sha256Base64Url(tokenValue)).issueTime(Date.from(NOW)).build()
        );
        hsJwt.sign(new MACSigner(hmacBytes));
        assertThatThrownBy(() -> validator.validate(hsJwt.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("Unsupported");

        // Reject private JWK embedded in header
        String rawPrivHeader = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"typ\":\"dpop+jwt\",\"alg\":\"ES256\",\"jwk\":" + ecKey.toJSONString() + "}")
                        .getBytes(StandardCharsets.UTF_8)
        );
        String rawPayload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"jti\":\"j2\",\"htm\":\"POST\",\"htu\":\"https://api/x\",\"iat\":" + NOW.getEpochSecond() + "}")
                        .getBytes(StandardCharsets.UTF_8)
        );
        String fakePrivDpop = rawPrivHeader + "." + rawPayload + ".sig";
        assertThatThrownBy(() -> validator.validate(fakePrivDpop, tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class);

        // Reject wrong htm, wrong htu, wrong ath, and expired iat
        SignedJWT badHtm = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(ecKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j-htm").claim("htm", "GET").claim("htu", "https://api/x")
                        .claim("ath", Rfc9449DpopValidator.sha256Base64Url(tokenValue)).issueTime(Date.from(NOW)).build()
        );
        badHtm.sign(new ECDSASigner(ecKey));
        assertThatThrownBy(() -> validator.validate(badHtm.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("htm");

        SignedJWT badHtu = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(ecKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j-htu").claim("htm", "POST").claim("htu", "https://api/other")
                        .claim("ath", Rfc9449DpopValidator.sha256Base64Url(tokenValue)).issueTime(Date.from(NOW)).build()
        );
        badHtu.sign(new ECDSASigner(ecKey));
        assertThatThrownBy(() -> validator.validate(badHtu.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("htu");

        SignedJWT badAth = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(ecKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j-ath").claim("htm", "POST").claim("htu", "https://api/x")
                        .claim("ath", "wrong-ath").issueTime(Date.from(NOW)).build()
        );
        badAth.sign(new ECDSASigner(ecKey));
        assertThatThrownBy(() -> validator.validate(badAth.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("ath");

        SignedJWT staleIat = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(ecKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j-iat").claim("htm", "POST").claim("htu", "https://api/x")
                        .claim("ath", Rfc9449DpopValidator.sha256Base64Url(tokenValue))
                        .issueTime(Date.from(NOW.minusSeconds(3600))).build()
        );
        staleIat.sign(new ECDSASigner(ecKey));
        assertThatThrownBy(() -> validator.validate(staleIat.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("iat");

        // Reject cnf.jkt mismatch
        SignedJWT wrongBinding = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(otherKey.toPublicJWK()).build(),
                new JWTClaimsSet.Builder().jwtID("j3").claim("htm", "POST").claim("htu", "https://api/x")
                        .claim("ath", Rfc9449DpopValidator.sha256Base64Url(tokenValue)).issueTime(Date.from(NOW)).build()
        );
        wrongBinding.sign(new ECDSASigner(otherKey));
        assertThatThrownBy(() -> validator.validate(wrongBinding.serialize(), tokenValue, jwt, "POST", "https://api/x"))
                .isInstanceOf(DpopValidationException.class)
                .hasMessageContaining("thumbprint");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldFailExplicitlyWhenKafkaTemplateMissingOrFutureFails() {
        ObjectProvider<KafkaTemplate<String, String>> emptyProvider = Mockito.mock(ObjectProvider.class);
        KafkaOutboxBrokerPublisher missingTemplate = new KafkaOutboxBrokerPublisher(emptyProvider, 1000);
        DefinedScheduleOutboxEvent event = new DefinedScheduleOutboxEvent(
                "evt-1", "evt.of.consent.v1", "evt.of.consent.v1", "CONS-1", "CONS-1",
                "{}", "/open-finance/defined-schedule-consents", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                null, Instant.parse("2026-12-05T10:00:00Z"), "PENDING", 0, null
        );
        assertThatThrownBy(() -> missingTemplate.publishAndAwaitAck(event))
                .isInstanceOf(IllegalStateException.class);

        KafkaTemplate<String, String> failingKafka = Mockito.mock(KafkaTemplate.class);
        ObjectProvider<KafkaTemplate<String, String>> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(failingKafka);
        Mockito.when(failingKafka.send(Mockito.any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        KafkaOutboxBrokerPublisher publisher = new KafkaOutboxBrokerPublisher(provider, 1000);
        assertThatThrownBy(() -> publisher.publishAndAwaitAck(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Kafka broker ACK failed");
    }
}
