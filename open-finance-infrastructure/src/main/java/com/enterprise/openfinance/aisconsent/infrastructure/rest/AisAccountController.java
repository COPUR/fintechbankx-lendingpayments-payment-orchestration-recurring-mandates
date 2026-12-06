package com.enterprise.openfinance.aisconsent.infrastructure.rest;

import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import com.enterprise.openfinance.aisconsent.domain.model.AisAccountsReadResult;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.enterprise.openfinance.aisconsent.domain.port.in.AisReadUseCase;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisAccountsQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisBalancesQuery;
import com.enterprise.openfinance.aisconsent.domain.query.ReadAisTransactionsQuery;
import com.enterprise.openfinance.aisconsent.infrastructure.rest.dto.AisReadResponses;
import com.enterprise.openfinance.runtime.PublicUrlResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/accounts", "/open-finance/v1/accounts"})
public class AisAccountController {

    private final AisReadUseCase readUseCase;
    private final PublicUrlResolver publicUrlResolver;

    public AisAccountController(
            AisReadUseCase readUseCase,
            ObjectProvider<PublicUrlResolver> publicUrlResolverProvider
    ) {
        this.readUseCase = readUseCase;
        this.publicUrlResolver = publicUrlResolverProvider.getIfAvailable(() -> new PublicUrlResolver("", false));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_accounts:read')")
    public ResponseEntity<AisReadResponses.AccountListResponse> listAccounts(
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader("X-Consent-ID") String consentId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            HttpServletRequest servletRequest
    ) {
        AisConsentController.validateInteractionId(interactionId);
        String tppId = AisConsentController.resolveVerifiedTppId(financialId);
        AisAccountsReadResult result = readUseCase.listAccounts(
                new ReadAisAccountsQuery(consentId.trim(), tppId, interactionId)
        );
        String selfUrl = publicUrlResolver.publicUrl(
                servletRequest.getRequestURI(),
                servletRequest.getHeader("X-Forwarded-Proto"),
                servletRequest.getHeader("X-Forwarded-Host")
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .header("X-OF-Cache", result.cacheHit() ? "HIT" : "MISS")
                .body(AisReadResponses.AccountListResponse.from(result.accounts(), selfUrl));
    }

    @GetMapping("/{accountId}/balances")
    @PreAuthorize("hasAuthority('SCOPE_accounts:read')")
    public ResponseEntity<AisReadResponses.BalanceResponse> getBalances(
            @PathVariable String accountId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader("X-Consent-ID") String consentId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId
    ) {
        AisConsentController.validateInteractionId(interactionId);
        String tppId = AisConsentController.resolveVerifiedTppId(financialId);
        List<AisBalance> balances = readUseCase.getBalances(
                new ReadAisBalancesQuery(consentId.trim(), tppId, accountId, interactionId)
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisReadResponses.BalanceResponse.from(balances));
    }

    @GetMapping("/{accountId}/transactions")
    @PreAuthorize("hasAuthority('SCOPE_accounts:read')")
    public ResponseEntity<AisReadResponses.TransactionResponse> getTransactions(
            @PathVariable String accountId,
            @RequestHeader("X-FAPI-Interaction-ID") String interactionId,
            @RequestHeader("X-Consent-ID") String consentId,
            @RequestHeader(value = "x-fapi-financial-id", required = false) String financialId,
            @RequestParam(value = "fromBookingDateTime", required = false) String fromRaw,
            @RequestParam(value = "toBookingDateTime", required = false) String toRaw
    ) {
        AisConsentController.validateInteractionId(interactionId);
        String tppId = AisConsentController.resolveVerifiedTppId(financialId);
        Instant from = parseOptionalInstant(fromRaw, "fromBookingDateTime");
        Instant to = parseOptionalInstant(toRaw, "toBookingDateTime");
        List<AisTransaction> transactions = readUseCase.getTransactions(
                new ReadAisTransactionsQuery(consentId.trim(), tppId, accountId, from, to, interactionId)
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).noStore())
                .header("X-FAPI-Interaction-ID", interactionId)
                .body(AisReadResponses.TransactionResponse.from(transactions));
    }

    private static Instant parseOptionalInstant(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new AisRuleViolationException(field + " must be a valid ISO-8601 timestamp");
        }
    }
}
