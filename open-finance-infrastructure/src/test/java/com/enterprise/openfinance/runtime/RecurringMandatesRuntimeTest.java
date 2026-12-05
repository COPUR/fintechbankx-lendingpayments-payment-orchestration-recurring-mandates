package com.enterprise.openfinance.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.mock.web.MockHttpServletRequest;

@Tag("unit")
class RecurringMandatesRuntimeTest {

    @Test
    void resolvesPublicUrlFromEnvBaseOrForwardedHeadersOrRelativeFallback() {
        PublicUrlResolver configured = new PublicUrlResolver("https://openfinance.example.ae/");
        assertThat(configured.publicUrl("/open-finance/v1/vrp/payments", null, null))
                .isEqualTo("https://openfinance.example.ae/open-finance/v1/vrp/payments");
        assertThat(configured.publicUrl("actuator/health", null, null))
                .isEqualTo("https://openfinance.example.ae/actuator/health");

        PublicUrlResolver proxied = new PublicUrlResolver("");
        assertThat(proxied.publicUrl("/consents", "https", "gw.openfinance.internal"))
                .isEqualTo("https://gw.openfinance.internal/consents");
        assertThat(proxied.publicUrl("", null, null))
                .isEqualTo("/");
    }

    @Test
    void extractsDpopAndBearerTokensAndRejectsUnsupportedSchemes() {
        MockHttpServletRequest dpopReq = new MockHttpServletRequest();
        dpopReq.addHeader("Authorization", "DPoP jwt-dpop-123");
        assertThat(RuntimeSecurityConfiguration.resolveBearerOrDpopToken(dpopReq)).isEqualTo("jwt-dpop-123");

        MockHttpServletRequest bearerReq = new MockHttpServletRequest();
        bearerReq.addHeader("Authorization", "Bearer jwt-bearer-456");
        assertThat(RuntimeSecurityConfiguration.resolveBearerOrDpopToken(bearerReq)).isEqualTo("jwt-bearer-456");

        MockHttpServletRequest basicReq = new MockHttpServletRequest();
        basicReq.addHeader("Authorization", "Basic abc");
        assertThat(RuntimeSecurityConfiguration.resolveBearerOrDpopToken(basicReq)).isNull();

        MockHttpServletRequest blankReq = new MockHttpServletRequest();
        blankReq.addHeader("Authorization", "DPoP   ");
        assertThat(RuntimeSecurityConfiguration.resolveBearerOrDpopToken(blankReq)).isNull();

        HttpServletRequest missingReq = mock(HttpServletRequest.class);
        when(missingReq.getHeader("Authorization")).thenReturn(null);
        assertThat(RuntimeSecurityConfiguration.resolveBearerOrDpopToken(missingReq)).isNull();
    }

    @Test
    void exposesIsolatedRuntimeSpringBootApplicationMetadata() {
        SpringBootApplication annotation =
                RecurringMandatesServiceApplication.class.getAnnotation(SpringBootApplication.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.scanBasePackages()).containsExactly(
                "com.enterprise.openfinance.recurringpayments",
                "com.enterprise.openfinance.runtime"
        );
    }
}
