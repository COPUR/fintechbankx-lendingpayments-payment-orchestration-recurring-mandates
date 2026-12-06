package com.enterprise.openfinance.recurringpayments.infrastructure.cop;

import com.enterprise.openfinance.recurringpayments.domain.exception.CopUnavailableException;
import com.enterprise.openfinance.recurringpayments.domain.exception.ForbiddenException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationCancelledException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeConfirmationRequiredException;
import com.enterprise.openfinance.recurringpayments.domain.exception.PayeeVerificationFailedException;
import com.enterprise.openfinance.recurringpayments.domain.model.CopMatchStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.VrpCopAuditRecord;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.JpaVrpCopAuditAdapter;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpCopAuditEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpCopAuditJpaRepository;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.RecurringPaymentController;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.RecurringPaymentExceptionHandler;
import com.enterprise.openfinance.recurringpayments.infrastructure.rest.dto.VrpPaymentRequest;
import com.enterprise.openfinance.recurringpayments.domain.port.in.RecurringPaymentUseCase;
import com.enterprise.openfinance.runtime.RuntimeSecurityConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConfirmationOfPayeeAdaptersTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void dryRunAdapterMatchesExactCloseAndMismatch() {
        DryRunConfirmationOfPayeeAdapter adapter = new DryRunConfirmationOfPayeeAdapter();
        assertThat(adapter.verify("Fatima Al Zahra", "AE07 0331 2345 6789 0123 456", "AED").status())
                .isEqualTo(CopMatchStatus.MATCH);
        assertThat(adapter.verify("Fatima Alzahra", "AE070331234567890123456", "AED").status())
                .isEqualTo(CopMatchStatus.CLOSE);
        assertThat(adapter.verify("John Smith", "AE070331234567890123456", "AED").status())
                .isEqualTo(CopMatchStatus.NO);
        assertThat(adapter.verify(" ", "AE070331234567890123456", "AED").status())
                .isEqualTo(CopMatchStatus.NO);
    }

    @Test
    void httpAdapterParsesResponsesAndFailsClosedOnErrors() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>("{\"Data\":{\"MatchResult\":\"match\",\"CheckId\":\"c1\",\"MatchedName\":\"Fatima Al Zahra\"}}");
        AtomicReference<Integer> statusRef = new AtomicReference<>(200);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/confirmation-of-payee/confirmation", exchange -> {
            byte[] bytes = bodyRef.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusRef.get(), bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            HttpConfirmationOfPayeeAdapter adapter = new HttpConfirmationOfPayeeAdapter(baseUrl, 1500, mapper);
            assertThat(adapter.verify("Fatima Al Zahra", "AE07", "AED").status()).isEqualTo(CopMatchStatus.MATCH);

            bodyRef.set("{\"Data\":{\"MatchResult\":\"close\",\"CheckId\":\"c2\"}}");
            assertThat(adapter.verify("Fatima Alzahra", "AE07", "AED").status()).isEqualTo(CopMatchStatus.CLOSE);

            bodyRef.set("{\"Data\":{\"MatchResult\":\"no\"}}");
            assertThat(adapter.verify("Other", "AE07", "AED").status()).isEqualTo(CopMatchStatus.NO);

            bodyRef.set("{\"Data\":{\"MatchResult\":\"unknown\"}}");
            assertThatThrownBy(() -> adapter.verify("Other", "AE07", "AED"))
                    .isInstanceOf(CopUnavailableException.class);

            statusRef.set(503);
            assertThatThrownBy(() -> adapter.verify("Other", "AE07", "AED"))
                    .isInstanceOf(CopUnavailableException.class);
        } finally {
            server.stop(0);
        }

        assertThatThrownBy(() -> new HttpConfirmationOfPayeeAdapter("", 1000, mapper))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HttpConfirmationOfPayeeAdapter("ftp://bad-host", 1000, mapper))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void configurationAndPersistenceAndHandlersWorkFailClosed() {
        ConfirmationOfPayeeProperties props = new ConfirmationOfPayeeProperties();
        ConfirmationOfPayeeConfiguration cfg = new ConfirmationOfPayeeConfiguration();
        assertThat(cfg.confirmationOfPayeePort(props, mapper)).isInstanceOf(DryRunConfirmationOfPayeeAdapter.class);

        props.setMode("http");
        props.setServiceUrl("http://127.0.0.1:18999");
        assertThat(cfg.confirmationOfPayeePort(props, mapper)).isInstanceOf(HttpConfirmationOfPayeeAdapter.class);

        props.setMode("invalid");
        props.setLiveEnabled(false);
        assertThatThrownBy(() -> cfg.confirmationOfPayeePort(props, mapper)).isInstanceOf(IllegalStateException.class);

        VrpCopAuditJpaRepository repo = mock(VrpCopAuditJpaRepository.class);
        when(repo.findByTppIdAndIdempotencyKey("tpp-1", "idem-1")).thenReturn(Optional.empty());
        JpaVrpCopAuditAdapter auditAdapter = new JpaVrpCopAuditAdapter(repo);
        auditAdapter.record(new VrpCopAuditRecord(
                "aud-1", "cons-1", "tpp-1", "idem-1", "Fatima", "AE1",
                CopMatchStatus.MATCH, "chk-1", "not-needed", 201, "ACCEPTED", Instant.now()
        ));
        verify(repo).saveAndFlush(any(VrpCopAuditEntity.class));

        RecurringPaymentExceptionHandler handler = new RecurringPaymentExceptionHandler();
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-FAPI-Interaction-ID")).thenReturn("ix-1");
        assertThat(handler.handlePayeeVerificationFailed(new PayeeVerificationFailedException("no", "no", "c1"), req).getStatusCode().value())
                .isEqualTo(422);
        assertThat(handler.handlePayeeConfirmationRequired(new PayeeConfirmationRequiredException("req", "close", "c2"), req).getStatusCode().value())
                .isEqualTo(422);
        assertThat(handler.handlePayeeConfirmationCancelled(new PayeeConfirmationCancelledException("can", "close", "c3"), req).getStatusCode().value())
                .isEqualTo(409);
        assertThat(handler.handleCopUnavailable(new CopUnavailableException("down"), req).getStatusCode().value())
                .isEqualTo(503);

        SecurityContextHolder.clearContext();
        RecurringPaymentController controller = new RecurringPaymentController(mock(RecurringPaymentUseCase.class));
        assertThatThrownBy(() -> controller.submitPayment(
                "DPoP tok",
                "proof",
                "ix-1",
                null,
                "idem-1",
                new VrpPaymentRequest(new VrpPaymentRequest.Data(
                        "cons-1", new VrpPaymentRequest.Amount("10.00", "AED")
                ))
        )).isInstanceOf(ForbiddenException.class);

        RuntimeSecurityConfiguration sec = new RuntimeSecurityConfiguration();
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> emptyRedis = mock(ObjectProvider.class);
        when(emptyRedis.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> sec.dpopReplayStore(emptyRedis, "postgres-redis"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(RuntimeSecurityConfiguration.buildTokenValidator("https://issuer", "aud")).isNotNull();
    }
}
