package com.enterprise.openfinance.acceptance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Deterministic test-data builder for Al Tareq AIS/PIS consents, accounts, balances,
 * single instant payments, and WireMock LFI bank-rail stubs using a fixed UTC business clock.
 */
public final class ConsentBuilder {

    public static final Clock FIXED_CLOCK =
        Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private String customerId = "cust-001";
    private String participantId = "BANK-TPP01";
    private List<String> permissions = List.of("ReadAccounts", "ReadBalances", "ReadTransactions");
    private String purpose = "OPF_ACCEPTANCE_V01";
    private int validDays = 90;
    private BigDecimal limitAmount = new BigDecimal("1000.00");
    private String currency = "AED";

    private ConsentBuilder() {}

    public static ConsentBuilder aConsent() {
        return new ConsentBuilder();
    }

    public ConsentBuilder customerId(String customerId) {
        this.customerId = customerId;
        return this;
    }

    public ConsentBuilder participantId(String participantId) {
        this.participantId = participantId;
        return this;
    }

    public ConsentBuilder permissions(List<String> permissions) {
        this.permissions = List.copyOf(permissions);
        return this;
    }

    public ConsentBuilder validDays(int validDays) {
        this.validDays = validDays;
        return this;
    }

    public ConsentBuilder limit(String amount, String currency) {
        this.limitAmount = new BigDecimal(amount);
        this.currency = currency;
        return this;
    }

    public Instant fixedNow() {
        return Instant.now(FIXED_CLOCK);
    }

    public Instant fixedExpiry() {
        return fixedNow().plus(validDays, ChronoUnit.DAYS);
    }

    public String buildCreateConsentJson() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("customerId", customerId);
        root.put("participantId", participantId);
        ArrayNode scopes = root.putArray("scopes");
        for (String perm : permissions) {
            scopes.add(perm);
        }
        root.put("purpose", purpose);
        root.put("expiresAt", fixedExpiry().toString());
        return root.toString();
    }

    public String buildSinglePaymentJson(String consentId, String amount, String cur) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("ConsentId", consentId);
        ObjectNode amountNode = data.putObject("InstructedAmount");
        amountNode.put("Amount", new BigDecimal(amount).toPlainString());
        amountNode.put("Currency", cur);
        return root.toString();
    }

    public String buildConsentStateJson(String consentId, String status) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("consentId", consentId);
        root.put("customerId", customerId);
        root.put("participantId", participantId);
        root.put("status", status);
        ArrayNode scopes = root.putArray("scopes");
        for (String perm : permissions) {
            scopes.add(perm);
        }
        root.put("purpose", purpose);
        root.put("createdAt", fixedNow().toString());
        root.put("expiresAt", fixedExpiry().toString());
        if ("Authorised".equals(status)) {
            root.put("authorizedAt", fixedNow().toString());
        }
        root.put("active", "Authorised".equals(status));
        return root.toString();
    }

    public String buildAccountsJson(String accountId) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        ArrayNode accounts = data.putArray("Account");
        ObjectNode acc = accounts.addObject();
        acc.put("AccountId", accountId);
        acc.put("CustomerId", customerId);
        acc.put("Currency", currency);
        acc.put("AccountType", "Personal");
        acc.put("Status", "Enabled");
        return root.toString();
    }

    public String buildBalancesJson(String accountId, String amount, String cur) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        ArrayNode balances = data.putArray("Balance");
        ObjectNode bal = balances.addObject();
        bal.put("AccountId", accountId);
        bal.put("Type", "InterimAvailable");
        ObjectNode amt = bal.putObject("Amount");
        amt.put("Amount", amount);
        amt.put("Currency", cur);
        return root.toString();
    }

    public String buildSinglePaymentResponseJson(
        String paymentId,
        String consentId,
        String amount,
        String cur,
        String status
    ) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("PaymentId", paymentId);
        data.put("ConsentId", consentId);
        data.put("Status", status);
        ObjectNode amt = data.putObject("InstructedAmount");
        amt.put("Amount", new BigDecimal(amount).toPlainString());
        amt.put("Currency", cur);
        data.put("CreationDateTime", fixedNow().toString());
        return root.toString();
    }

    public String buildConsentCloudEventJson(String consentId, String status) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("eventType", "AIS_CONSENT_" + status.toUpperCase());
        node.put("consentId", consentId);
        node.put("customerId", customerId);
        node.put("participantId", participantId);
        node.put("status", status);
        node.put("occurredAt", fixedNow().toString());
        return node.toString();
    }

    public String buildPaymentCommandEventJson(
        String paymentId,
        String consentId,
        String idempotencyKey,
        String amount,
        String cur
    ) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("eventType", "PAYMENT_EXECUTION_REQUESTED");
        node.put("paymentId", paymentId);
        node.put("consentId", consentId);
        node.put("idempotencyKey", idempotencyKey);
        node.put("amount", new BigDecimal(amount).toPlainString());
        node.put("currency", cur);
        node.put("occurredAt", fixedNow().toString());
        return node.toString();
    }

    public String buildWireMockMapping(String method, String urlPath, int status, String jsonBody) {
        return buildWireMockFapiMapping(method, urlPath, status, jsonBody, null);
    }

    public String buildWireMockFapiMapping(
        String method,
        String urlPath,
        int status,
        String jsonBody,
        String interactionId
    ) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode req = root.putObject("request");
        req.put("method", method);
        req.put("urlPath", urlPath);
        ObjectNode resp = root.putObject("response");
        resp.put("status", status);
        ObjectNode headers = resp.putObject("headers");
        headers.put("Content-Type", "application/json");
        headers.put("Cache-Control", "no-store");
        if (interactionId != null && !interactionId.isBlank()) {
            headers.put("X-FAPI-Interaction-ID", interactionId);
        }
        resp.put("body", jsonBody);
        return root.toString();
    }
}
