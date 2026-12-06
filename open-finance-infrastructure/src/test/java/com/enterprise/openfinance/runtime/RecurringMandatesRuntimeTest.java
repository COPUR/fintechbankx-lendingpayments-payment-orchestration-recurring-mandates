package com.enterprise.openfinance.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.enterprise.openfinance.definedschedule.infrastructure.security.Rfc9449DpopValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@Tag("unit")
class RecurringMandatesRuntimeTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T19:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void resolvesPublicUrlFromEnvBaseAndGatesForwardedHeadersBehindTrustFlag() {
        PublicUrlResolver configured = new PublicUrlResolver("https://openfinance.example.ae/", false);
        assertThat(configured.publicUrl("/open-finance/v1/vrp/payments", null, null))
                .isEqualTo("https://openfinance.example.ae/open-finance/v1/vrp/payments");
        assertThat(configured.publicUrl("actuator/health", null, null))
                .isEqualTo("https://openfinance.example.ae/actuator/health");

        PublicUrlResolver untrustedProxy = new PublicUrlResolver("", false);
        assertThat(untrustedProxy.publicUrl("/consents", "https", "evil.example.com"))
                .isEqualTo("/consents");

        PublicUrlResolver trustedProxy = new PublicUrlResolver("", true);
        assertThat(trustedProxy.publicUrl("/consents", "HTTPS", "gw.openfinance.internal:8443"))
                .isEqualTo("https://gw.openfinance.internal:8443/consents");
        assertThat(trustedProxy.publicUrl("/consents", "javascript", "gw.openfinance.internal"))
                .isEqualTo("/consents");
        assertThat(trustedProxy.publicUrl("/consents", "https", "evil.com/path@attacker"))
                .isEqualTo("/consents");
        assertThat(trustedProxy.publicUrl("", null, null))
                .isEqualTo("/");
    }

    @Test
    void extractsOnlyDpopTokensAndRejectsBearerOrUnsupportedSchemes() {
        MockHttpServletRequest dpopReq = new MockHttpServletRequest();
        dpopReq.addHeader("Authorization", "DPoP jwt-dpop-123");
        assertThat(RuntimeSecurityConfiguration.resolveDpopToken(dpopReq)).isEqualTo("jwt-dpop-123");

        MockHttpServletRequest bearerReq = new MockHttpServletRequest();
        bearerReq.addHeader("Authorization", "Bearer jwt-bearer-456");
        assertThat(RuntimeSecurityConfiguration.resolveDpopToken(bearerReq)).isNull();

        MockHttpServletRequest basicReq = new MockHttpServletRequest();
        basicReq.addHeader("Authorization", "Basic abc");
        assertThat(RuntimeSecurityConfiguration.resolveDpopToken(basicReq)).isNull();

        MockHttpServletRequest blankReq = new MockHttpServletRequest();
        blankReq.addHeader("Authorization", "DPoP   ");
        assertThat(RuntimeSecurityConfiguration.resolveDpopToken(blankReq)).isNull();

        HttpServletRequest missingReq = mock(HttpServletRequest.class);
        when(missingReq.getHeader("Authorization")).thenReturn(null);
        assertThat(RuntimeSecurityConfiguration.resolveDpopToken(missingReq)).isNull();
    }

    @Test
    void enforcesRfc9449DpopProofAndCnfJktBindingInRuntimeFilter() throws Exception {
        ECKey ecKey = new ECKeyGenerator(Curve.P_256).keyID("runtime-dpop-1").generate();
        String jkt = ecKey.computeThumbprint().toString();
        String accessToken = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ0cHAtMSJ9.sig";
        String requestUri = "http://localhost:8080/open-finance/v1/vrp/payments";

        RuntimeSecurityConfiguration.RuntimeDpopSecurityFilter filter =
                new RuntimeSecurityConfiguration.RuntimeDpopSecurityFilter(
                        new Rfc9449DpopValidator(FIXED_CLOCK),
                        new ObjectMapper().findAndRegisterModules()
                );

        try {
            // 1. Plain Bearer scheme rejected with 401
            MockHttpServletRequest bearerReq = vrpRequest("Bearer " + accessToken, "stub");
            MockHttpServletResponse bearerResp = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean(false);
            FilterChain failIfCalled = (req, res) -> called.set(true);
            filter.doFilter(bearerReq, bearerResp, failIfCalled);
            assertThat(bearerResp.getStatus()).isEqualTo(401);
            assertThat(bearerResp.getContentAsString()).contains("dpop_auth_scheme_required");
            assertThat(called).isFalse();

            // 2. Arbitrary DPoP stub header rejected with 401
            setJwtAuth(accessToken, Map.of("jkt", jkt));
            MockHttpServletRequest stubReq = vrpRequest("DPoP " + accessToken, "stub");
            MockHttpServletResponse stubResp = new MockHttpServletResponse();
            filter.doFilter(stubReq, stubResp, failIfCalled);
            assertThat(stubResp.getStatus()).isEqualTo(401);
            assertThat(stubResp.getContentAsString()).contains("dpop_malformed");

            // 3. Valid DPoP proof against JWT missing cnf.jkt rejected with 401
            String validProof = signDpopProof(ecKey, "POST", requestUri, accessToken, "jti-1");
            setJwtAuth(accessToken, null);
            MockHttpServletRequest missingCnfReq = vrpRequest("DPoP " + accessToken, validProof);
            MockHttpServletResponse missingCnfResp = new MockHttpServletResponse();
            filter.doFilter(missingCnfReq, missingCnfResp, failIfCalled);
            assertThat(missingCnfResp.getStatus()).isEqualTo(401);
            assertThat(missingCnfResp.getContentAsString()).contains("token_cnf_jkt_missing");

            // 4. Valid DPoP proof + matching cnf.jkt passes through filter chain
            String freshProof = signDpopProof(ecKey, "POST", requestUri, accessToken, "jti-2");
            setJwtAuth(accessToken, Map.of("jkt", jkt));
            MockHttpServletRequest okReq = vrpRequest("DPoP " + accessToken, freshProof);
            MockHttpServletResponse okResp = new MockHttpServletResponse();
            AtomicBoolean passed = new AtomicBoolean(false);
            filter.doFilter(okReq, okResp, (req, res) -> passed.set(true));
            assertThat(passed).isTrue();
            assertThat(okResp.getStatus()).isEqualTo(200);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void exposesIsolatedRuntimeSpringBootApplicationMetadata() {
        SpringBootApplication annotation =
                RecurringMandatesServiceApplication.class.getAnnotation(SpringBootApplication.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.scanBasePackages()).containsExactly(
                "com.enterprise.openfinance.recurringpayments",
                "com.enterprise.openfinance.aisconsent",
                "com.enterprise.openfinance.definedschedule",
                "com.enterprise.openfinance.runtime"
        );
    }

    @Test
    void validatesIssuerAudienceAndScopeExtraction() {
        Instant now = Instant.now();
        OAuth2TokenValidator<Jwt> validator =
                RuntimeSecurityConfiguration.buildTokenValidator("https://issuer.example", "open-finance-vrp");
        Jwt valid = Jwt.withTokenValue("tok-1")
                .header("alg", "RS256")
                .issuer("https://issuer.example")
                .audience(List.of("open-finance-vrp"))
                .subject("tpp-1")
                .claim("scope", "payments:consents:write payments:execute")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        assertThat(validator.validate(valid).hasErrors()).isFalse();

        Jwt wrongAud = Jwt.withTokenValue("tok-2")
                .header("alg", "RS256")
                .issuer("https://issuer.example")
                .audience(List.of("other-api"))
                .subject("tpp-1")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        assertThat(validator.validate(wrongAud).hasErrors()).isTrue();

        Jwt wrongIss = Jwt.withTokenValue("tok-3")
                .header("alg", "RS256")
                .issuer("https://evil.example")
                .audience(List.of("open-finance-vrp"))
                .subject("tpp-1")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        assertThat(validator.validate(wrongIss).hasErrors()).isTrue();

        Collection<GrantedAuthority> scopes = RuntimeSecurityConfiguration.extractScopes(valid);
        assertThat(scopes.stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("SCOPE_payments:consents:write", "SCOPE_payments:execute");
    }

    private static MockHttpServletRequest vrpRequest(String authHeader, String dpopProof) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/open-finance/v1/vrp/payments");
        req.setScheme("http");
        req.setServerName("localhost");
        req.setServerPort(8080);
        req.addHeader("Authorization", authHeader);
        req.addHeader("DPoP", dpopProof);
        req.addHeader("X-FAPI-Interaction-ID", "ix-runtime-test");
        return req;
    }

    private static void setJwtAuth(String tokenValue, Map<String, Object> cnfClaim) {
        Jwt.Builder builder = Jwt.withTokenValue(tokenValue)
                .header("alg", "RS256")
                .subject("tpp-agent-1")
                .issuedAt(FIXED_NOW)
                .expiresAt(FIXED_NOW.plusSeconds(300));
        if (cnfClaim != null) {
            builder.claim("cnf", cnfClaim);
        }
        Jwt jwt = builder.build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    private static String signDpopProof(
            ECKey ecKey,
            String method,
            String htu,
            String accessToken,
            String jti
    ) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(jti)
                .claim("htm", method)
                .claim("htu", htu)
                .claim("ath", Rfc9449DpopValidator.sha256Base64Url(accessToken))
                .issueTime(Date.from(FIXED_NOW))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(new JOSEObjectType("dpop+jwt"))
                .jwk(ecKey.toPublicJWK())
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new ECDSASigner(ecKey));
        return jwt.serialize();
    }
}
