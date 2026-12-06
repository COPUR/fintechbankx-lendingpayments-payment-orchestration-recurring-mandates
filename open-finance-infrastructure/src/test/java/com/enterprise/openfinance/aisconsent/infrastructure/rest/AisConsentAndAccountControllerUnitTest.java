package com.enterprise.openfinance.aisconsent.infrastructure.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentNotFoundException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisIdempotencyConflictException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccountsReadResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsent;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentOperationResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisConsentStatus;
import com.enterprise.openfinance.aisconsent.domain.model.AisPermission;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisConsentUseCase;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisReadUseCase;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisConsentResponse;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisErrorResponse;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisReadResponses;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AuthoriseAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.CreateAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.RejectAisConsentRequest;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.RevokeAisConsentRequest;
import com.enterprise.openfinance.runtime.PublicUrlResolver;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@Tag("unit")
class AisConsentAndAccountControllerUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void exercisesConsentAccountControllersJwtBindingAndProblemDetailsHandler() {
        AisConsentUseCase consentUseCase = mock(AisConsentUseCase.class);
        AisReadUseCase readUseCase = mock(AisReadUseCase.class);
        ObjectProvider<PublicUrlResolver> resolverProvider = mock(ObjectProvider.class);
        when(resolverProvider.getIfAvailable(any())).thenReturn(new PublicUrlResolver("https://api.example.ae", false));

        AisConsentController consentController = new AisConsentController(consentUseCase, resolverProvider);
        AisAccountController accountController = new AisAccountController(readUseCase, resolverProvider);
        AisConsentExceptionHandler handler = new AisConsentExceptionHandler();

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .claim("client_id", "tpp-agent-1")
                .subject("tpp-agent-1")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        AisConsent pending = new AisConsent(
                "C-1", "tpp-agent-1", "cust-001", Set.of(AisPermission.READ_ACCOUNTS), Set.of("ACC-1"),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, NOW.plusSeconds(3600),
                null, null, null, null, null, 0L
        );
        AisConsent revoked = pending.authorise(Set.of("ACC-1"), NOW).revoke("CustomerRevoked", NOW);
        when(consentUseCase.createConsent(any())).thenReturn(new AisConsentOperationResult(pending, false));
        when(consentUseCase.getConsent(any())).thenReturn(pending);
        when(consentUseCase.authoriseConsent(any())).thenReturn(pending.authorise(Set.of("ACC-1"), NOW));
        when(consentUseCase.rejectConsent(any())).thenReturn(pending.reject("No", NOW));
        when(consentUseCase.revokeConsent(any())).thenReturn(revoked);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/consents");
        req.addHeader("X-FAPI-Interaction-ID", "00-11111111111111111111111111111111-1111111111111111-01");

        ResponseEntity<AisConsentResponse> created = consentController.createConsent(
                "ix-1", "tpp-agent-1", "idem-1",
                new CreateAisConsentRequest(new CreateAisConsentRequest.Data(
                        "cust-001", List.of("ReadAccounts"), List.of("ACC-1"), NOW.plusSeconds(3600).toString())),
                req
        );
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(created.getHeaders().getFirst("X-OF-Idempotency")).isEqualTo("MISS");

        assertThat(consentController.getConsent("C-1", "ix-2", "tpp-agent-1", req).getStatusCode().value()).isEqualTo(200);
        assertThat(consentController.authoriseConsent("C-1", "ix-3", "tpp-agent-1",
                new AuthoriseAisConsentRequest("cust-001", "SCA-1", Set.of("ACC-1")), req)
                .getBody().data().status()).isEqualTo("Authorised");
        assertThat(consentController.rejectConsent("C-1", "ix-4", "tpp-agent-1",
                new RejectAisConsentRequest("No", "cust-001"), req)
                .getBody().data().status()).isEqualTo("Rejected");
        assertThat(consentController.revokeConsent("C-1", "ix-5", "tpp-agent-1",
                new RevokeAisConsentRequest("CustomerRevoked", "cust-001"), req)
                .getBody().data().revokedAt()).isEqualTo(NOW);

        assertThatThrownBy(() -> consentController.getConsent("C-1", "ix-6", "spoofed-tpp", req))
                .isInstanceOf(AisConsentForbiddenException.class);
        assertThatThrownBy(() -> AisConsentController.validateInteractionId(" "))
                .isInstanceOf(AisRuleViolationException.class);

        AisAccount acc = new AisAccount("ACC-1", "lfi-demo", "cust-001", "IBAN", "AE1", "Main", "CURRENT", "AED", "ACTIVE");
        when(readUseCase.listAccounts(any())).thenReturn(new AisAccountsReadResult(List.of(acc), true));
        when(readUseCase.getBalances(any())).thenReturn(List.of(
                new AisBalance("B1", "ACC-1", "InterimAvailable", new BigDecimal("100.00"), "AED", "Credit", NOW)));
        when(readUseCase.getTransactions(any())).thenReturn(List.of(
                new AisTransaction("T1", "ACC-1", new BigDecimal("50.00"), "AED", "Debit", "Booked", NOW, NOW, "Shop", "5411", "Coffee")));

        ResponseEntity<AisReadResponses.AccountListResponse> accResp = accountController.listAccounts("ix-7", "C-1", null, req);
        assertThat(accResp.getHeaders().getFirst("X-OF-Cache")).isEqualTo("HIT");
        assertThat(accResp.getBody().data().account()).hasSize(1);
        assertThat(accountController.getBalances("ACC-1", "ix-8", "C-1", null).getBody().data().balance()).hasSize(1);
        assertThat(accountController.getTransactions("ACC-1", "ix-9", "C-1", null, NOW.toString(), null)
                .getBody().data().transaction()).hasSize(1);

        ResponseEntity<AisErrorResponse> err403 = handler.handleForbidden(
                new AisConsentForbiddenException("consent-revoked", "Revoked"), req);
        assertThat(err403.getStatusCode().value()).isEqualTo(403);
        assertThat(err403.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(err403.getBody().type()).isEqualTo("consent-revoked");

        assertThat(handler.handleAccessDenied(new AccessDeniedException("denied"), req).getStatusCode().value()).isEqualTo(403);
        assertThat(handler.handleNotFound(new AisConsentNotFoundException("consent-not-found", "missing"), req).getStatusCode().value()).isEqualTo(404);
        assertThat(handler.handleConflict(new AisIdempotencyConflictException("dup"), req).getStatusCode().value()).isEqualTo(409);
        assertThat(handler.handleConflict(new OptimisticLockingFailureException("race"), req).getStatusCode().value()).isEqualTo(409);
        assertThat(handler.handleBadRequest(new AisRuleViolationException("bad"), req).getStatusCode().value()).isEqualTo(400);
    }
}
