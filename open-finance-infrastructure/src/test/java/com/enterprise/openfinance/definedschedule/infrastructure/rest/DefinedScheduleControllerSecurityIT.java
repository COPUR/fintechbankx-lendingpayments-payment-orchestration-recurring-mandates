package com.enterprise.openfinance.definedschedule.infrastructure.rest;

import com.enterprise.openfinance.definedschedule.DefinedScheduleTestApplication;
import com.enterprise.openfinance.definedschedule.application.DefinedScheduleEventPayloads;
import com.enterprise.openfinance.definedschedule.domain.model.InstalmentStatus;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedScheduleOutboxJpaRepository;
import com.enterprise.openfinance.definedschedule.infrastructure.persistence.repository.DefinedSchedulePaymentJpaRepository;
import com.enterprise.openfinance.definedschedule.infrastructure.security.Rfc9449DpopValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@SpringBootTest(classes = {
        DefinedScheduleTestApplication.class,
        DefinedScheduleControllerSecurityIT.TestSecurityConfig.class
})
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ds_security_it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class DefinedScheduleControllerSecurityIT {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DefinedSchedulePaymentJpaRepository paymentJpaRepository;

    @Autowired
    private DefinedScheduleOutboxJpaRepository outboxJpaRepository;

    @Autowired
    private TestKeyHolder keyHolder;

    @TestConfiguration
    static class TestSecurityConfig {

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }

        @Bean
        TestKeyHolder testKeyHolder() throws Exception {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair rsaPair = kpg.generateKeyPair();
            ECKey ecKey = new ECKeyGenerator(Curve.P_256).keyID("dpop-client-1").generate();
            return new TestKeyHolder((RSAPublicKey) rsaPair.getPublic(), (RSAPrivateKey) rsaPair.getPrivate(), ecKey);
        }

        @Bean
        @Primary
        JwtDecoder testJwtDecoder(TestKeyHolder keys, Clock testClock) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keys.rsaPublicKey())
                    .signatureAlgorithm(SignatureAlgorithm.RS256)
                    .build();
            // Bind JWT timestamp validation to the deterministic test Clock so FIXED_NOW tokens stay valid.
            JwtTimestampValidator timestampValidator = new JwtTimestampValidator();
            timestampValidator.setClock(testClock);
            decoder.setJwtValidator(timestampValidator);
            return decoder;
        }
    }

    static final class TestKeyHolder {
        private final RSAPublicKey rsaPublicKey;
        private final RSAPrivateKey rsaPrivateKey;
        private final ECKey dpopEcKey;

        TestKeyHolder(RSAPublicKey rsaPublicKey, RSAPrivateKey rsaPrivateKey, ECKey dpopEcKey) {
            this.rsaPublicKey = rsaPublicKey;
            this.rsaPrivateKey = rsaPrivateKey;
            this.dpopEcKey = dpopEcKey;
        }

        RSAPublicKey rsaPublicKey() {
            return rsaPublicKey;
        }

        String issueAccessToken(String tppId, String scopes) throws Exception {
            String jkt = dpopEcKey.toPublicJWK().computeThumbprint().toString();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(tppId)
                    .claim("client_id", tppId)
                    .claim("scope", scopes)
                    .claim("cnf", Map.of("jkt", jkt))
                    .issueTime(Date.from(FIXED_NOW))
                    .expirationTime(Date.from(FIXED_NOW.plusSeconds(600)))
                    .build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("issuer-1").build(), claims);
            jwt.sign(new RSASSASigner(rsaPrivateKey));
            return jwt.serialize();
        }

        String issueDpopProof(String method, String canonicalUri, String accessToken, String jti) throws Exception {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .jwtID(jti)
                    .claim("htm", method)
                    .claim("htu", canonicalUri)
                    .claim("ath", Rfc9449DpopValidator.sha256Base64Url(accessToken))
                    .issueTime(Date.from(FIXED_NOW))
                    .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                    .type(new JOSEObjectType("dpop+jwt"))
                    .jwk(dpopEcKey.toPublicJWK())
                    .build();
            SignedJWT proof = new SignedJWT(header, claims);
            proof.sign(new ECDSASigner(dpopEcKey));
            return proof.serialize();
        }
    }

    @Test
    void shouldEnforceDpopJwtScopesStrictDtosAndPersistFailureAuditWithoutRollback() throws Exception {
        String writeScopeToken = keyHolder.issueAccessToken(
                "tpp-alpha",
                "payments:consents:write payments:consents:read payments:execute payments:read"
        );
        String createUrl = "http://localhost/open-finance/v1/defined-schedule-consents";
        String createBody = """
                {
                  "psuId": "psu-001",
                  "mandateId": "mandate-opf-08",
                  "currency": "AED",
                  "maxPaymentAmountMinorUnits": 50000,
                  "maxTotalAmountMinorUnits": 100000,
                  "maxPaymentCount": 2,
                  "executionWindowDaysBefore": 0,
                  "executionWindowDaysAfter": 1,
                  "allowedCreditors": [
                    {
                      "creditorId": "CRED-UTIL",
                      "schemeName": "IBAN",
                      "identification": "AE070331234567890123456",
                      "name": "Gulf Solar Utilities"
                    }
                  ],
                  "schedule": [
                    {
                      "sequenceNumber": 1,
                      "dueDate": "%s",
                      "amountMinorUnits": 50000,
                      "creditorId": "CRED-UTIL"
                    },
                    {
                      "sequenceNumber": 2,
                      "dueDate": "%s",
                      "amountMinorUnits": 50000,
                      "creditorId": "CRED-UTIL"
                    }
                  ],
                  "expiresAt": "2027-06-01T00:00:00Z"
                }
                """.formatted(TODAY, TODAY.plusDays(30));

        // 1. Plain Bearer rejected (RFC 9449 DPoP required)
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "Bearer " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-1")
                        .header("Idempotency-Key", "idem-it-bearer-rej")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("dpop_auth_scheme_required"));

        // 2. Spoofed X-RBAC-Scopes cannot elevate insufficient JWT scope -> 403
        String readOnlyToken = keyHolder.issueAccessToken("tpp-alpha", "payments:consents:read");
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "DPoP " + readOnlyToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, readOnlyToken, UUID.randomUUID().toString()))
                        .header("X-RBAC-Scopes", "payments:consents:write payments:execute")
                        .header("X-FAPI-Interaction-ID", "ix-sec-2")
                        .header("Idempotency-Key", "request-scope-forbid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("insufficient_scope"));

        // 3. Unknown DTO property rejected with 400 (strict @JsonIgnoreProperties(ignoreUnknown = false))
        String unknownPropBody = """
                {
                  "psuId": "psu-001",
                  "currency": "AED",
                  "maxPaymentAmountMinorUnits": 50000,
                  "maxTotalAmountMinorUnits": 100000,
                  "maxPaymentCount": 1,
                  "allowedCreditors": [{"creditorId":"C1","schemeName":"IBAN","identification":"AE123","name":"C"}],
                  "schedule": [{"sequenceNumber":1,"dueDate":"%s","amountMinorUnits":50000,"creditorId":"C1"}],
                  "expiresAt": "2027-06-01T00:00:00Z",
                  "rogueField": "rejected"
                }
                """.formatted(TODAY);
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-3")
                        .header("Idempotency-Key", "idem-it-unknown-prop")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownPropBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_request"));

        // 4. Create consent -> 201 + DPoP replay protection verified
        String replayJti = "jti-replay-check-1";
        MvcResult createRes = mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, writeScopeToken, replayJti))
                        .header("X-FAPI-Interaction-ID", "ix-sec-4")
                        .header("Idempotency-Key", "idem-it-create-01")
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-OF-Idempotency", "MISS"))
                .andExpect(jsonPath("$.status").value("AWAITING_AUTHORISATION"))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createRes.getResponse().getContentAsString());
        String consentId = createdJson.get("consentId").asText();

        // Reuse same jti -> 401 dpop_replay_detected
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, writeScopeToken, replayJti))
                        .header("X-FAPI-Interaction-ID", "ix-sec-5")
                        .header("Idempotency-Key", "idem-it-create-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("dpop_replay_detected"));

        // 5. Idempotent replay of createConsent -> 200 HIT
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", createUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-6")
                        .header("Idempotency-Key", "idem-it-create-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isOk())
                .andExpect(header().string("X-OF-Idempotency", "HIT"));

        // 6. Authorise consent
        String authUrl = "http://localhost/open-finance/v1/defined-schedule-consents/" + consentId + "/authorise";
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents/" + consentId + "/authorise")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", authUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-7")
                        .header("Idempotency-Key", "idem-it-auth-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"psuAuthReference\":\"sca-psu-999\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHORISED"));

        // 7. Denied execution (unallowlisted creditor) -> 422 AND failure/outbox rows MUST commit (noRollbackFor)!
        String payUrl = "http://localhost/open-finance/v1/defined-schedule-consents/" + consentId + "/payments";
        String badCreditorPayload = """
                {
                  "sequenceNumber": 1,
                  "creditorId": "ROGUE-CRED",
                  "amountMinorUnits": 50000,
                  "currency": "AED",
                  "executionDate": "%s"
                }
                """.formatted(TODAY);
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents/" + consentId + "/payments")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", payUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-8")
                        .header("Idempotency-Key", "idem-it-pay-fail")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badCreditorPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("creditor_mismatch"));

        assertThat(paymentJpaRepository.findByConsentIdOrderByCreatedAtAsc(consentId))
                .anySatisfy(p -> {
                    assertThat(p.getStatus()).isEqualTo(InstalmentStatus.FAILED);
                    assertThat(p.getFailureCode()).isEqualTo("creditor_mismatch");
                });
        assertThat(outboxJpaRepository.findAll())
                .anyMatch(e -> DefinedScheduleEventPayloads.TOPIC_PAYMENT_FAILED.equals(e.getTopic()));

        // 7b. Client-supplied future executionDate cannot bypass server Clock window on day 1 -> 422 outside_execution_window
        String futureBypassPayload = """
                {
                  "sequenceNumber": 2,
                  "creditorId": "CRED-UTIL",
                  "amountMinorUnits": 50000,
                  "currency": "AED",
                  "executionDate": "%s"
                }
                """.formatted(TODAY.plusDays(30));
        mockMvc.perform(post("/open-finance/v1/defined-schedule-consents/" + consentId + "/payments")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", payUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-8b")
                        .header("Idempotency-Key", "idem-it-pay-early-bypass")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureBypassPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("outside_execution_window"));

        assertThat(paymentJpaRepository.findByConsentIdOrderByCreatedAtAsc(consentId))
                .anySatisfy(p -> {
                    assertThat(p.getStatus()).isEqualTo(InstalmentStatus.FAILED);
                    assertThat(p.getFailureCode()).isEqualTo("outside_execution_window");
                });

        // 8. Valid scheduled instalment execution #1 -> 201 + GET payment + GET consent + DELETE revoke
        String okPayPayload = """
                {
                  "sequenceNumber": 1,
                  "creditorId": "CRED-UTIL",
                  "amountMinorUnits": 50000,
                  "currency": "AED",
                  "executionDate": "%s"
                }
                """.formatted(TODAY);
        MvcResult payRes = mockMvc.perform(post("/open-finance/v1/defined-schedule-consents/" + consentId + "/payments")
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("POST", payUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-9")
                        .header("Idempotency-Key", "idem-it-pay-ok1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(okPayPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andReturn();
        String paymentId = objectMapper.readTree(payRes.getResponse().getContentAsString()).get("paymentId").asText();

        String getConsentUrl = "http://localhost/open-finance/v1/defined-schedule-consents/" + consentId;
        mockMvc.perform(get("/open-finance/v1/defined-schedule-consents/" + consentId)
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("GET", getConsentUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule[0].status").value("SETTLED"));

        String getPaymentUrl = "http://localhost/open-finance/v1/defined-schedule-payments/" + paymentId;
        mockMvc.perform(get("/open-finance/v1/defined-schedule-payments/" + paymentId)
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("GET", getPaymentUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentId").value(paymentId));

        mockMvc.perform(delete("/open-finance/v1/defined-schedule-consents/" + consentId)
                        .header("Authorization", "DPoP " + writeScopeToken)
                        .header("DPoP", keyHolder.issueDpopProof("DELETE", getConsentUrl, writeScopeToken, UUID.randomUUID().toString()))
                        .header("X-FAPI-Interaction-ID", "ix-sec-12")
                        .header("Idempotency-Key", "idem-it-rev-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"customer_cancelled\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.schedule[1].status").value("CANCELLED"));
    }
}
