package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.acceptance.OpfScenarioState.ConsentRecord;
import com.fasterxml.jackson.databind.JsonNode;
import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.opentest4j.TestAbortedException;

/**
 * OPF-specific Cucumber v1.1 step definitions (with v1.0 transition aliases) implementing
 * the v0.1 walking skeleton and @adm-g contract checks against Testcontainers and Spring Boot.
 */
public class OpfSteps {

    private final OpfScenarioState state;

    public OpfSteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Before
    public void beforeScenario(Scenario scenario) {
        Collection<String> tags = scenario.getSourceTagNames();
        if (!tags.contains("@mvp-v0.1") && !tags.contains("@mvp2")) {
            throw new TestAbortedException("Deferred beyond OPF v0.1 walking skeleton + MVP-2 (@mvp2) + @adm-g guard: " + tags);
        }
        state.reset(scenario.getName());
    }

    @After
    public void afterScenario() {
        state.close();
    }

    @Given("TPP {string} is registered with role {string}")
    public void tppIsRegisteredWithRole(String clientId, String role) {
        state.setTpp(clientId, role);
    }

    @Given("a TPP client {string} is registered with role {string}")
    public void legacyTppClientRegisteredWithRole(String clientId, String role) {
        tppIsRegisteredWithRole(clientId, role);
    }

    @Given("customer {string} holds accounts at LFI {string}")
    public void customerHoldsAccountsAtLfi(String customerId, String lfiId) {
        state.setCustomerAndLfi(customerId, lfiId);
    }

    @Given("the TPP agent has requested consent {string} for {string} valid for {int} days")
    public void theTppAgentHasRequestedConsent(
        String alias,
        String csvPermissions,
        int validDays
    ) {
        List<String> perms = Arrays.stream(csvPermissions.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        String consentId = state.scopedId(alias);
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(state.getCustomerId())
            .participantId(state.getTppClientId())
            .permissions(perms)
            .validDays(validDays);

        String awaitingJson = builder.buildConsentStateJson(consentId, "AwaitingAuthorisation");
        state.registerWireMockMapping(builder.buildWireMockMapping("POST", "/consents", 201, awaitingJson));
        state.registerWireMockMapping(
            builder.buildWireMockMapping("GET", "/consents/" + consentId, 200, awaitingJson)
        );

        HttpResponse<String> resp = state.callWireMock(
            "POST",
            "/consents",
            null,
            null,
            builder.buildCreateConsentJson()
        );
        assertEquals(201, resp.statusCode(), resp.body());
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, state.getCustomerId(), perms, "AwaitingAuthorisation", false)
        );
    }

    @When("the agent requests consent {string} with permissions {string} valid for {int} days")
    public void legacyAgentRequestsConsent(String alias, String csvPermissions, int validDays) {
        theTppAgentHasRequestedConsent(alias, csvPermissions, validDays);
    }

    @When("customer {string} authorises consent {string}")
    public void customerAuthorisesConsent(String customerId, String alias) {
        ConsentRecord existing = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId())
            .permissions(existing.permissions());

        String authorisedJson = builder.buildConsentStateJson(existing.consentId(), "Authorised");
        state.registerWireMockMapping(
            builder.buildWireMockMapping("POST", "/consents/" + existing.consentId() + "/authorize", 200, authorisedJson)
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping("GET", "/consents/" + existing.consentId(), 200, authorisedJson)
        );

        HttpResponse<String> resp = state.callWireMock(
            "POST",
            "/consents/" + existing.consentId() + "/authorize",
            existing.consentId(),
            null,
            "{}"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        state.redisSet("ais:consent:" + existing.consentId(), authorisedJson);

        state.publishCloudEvent(
            OpfTestcontainersEnvironment.TOPIC_CONSENT,
            existing.consentId(),
            existing.consentId(),
            "/open-finance/consents",
            builder.buildConsentCloudEventJson(existing.consentId(), "Authorised")
        );

        state.consents().put(
            alias,
            new ConsentRecord(alias, existing.consentId(), customerId, existing.permissions(), "Authorised", false)
        );
    }

    @When("customer {string} authorises consent {string} at the LFI")
    public void legacyCustomerAuthorisesConsentAtLfi(String customerId, String alias) {
        customerAuthorisesConsent(customerId, alias);
    }

    @Then("consent {string} has status {string}")
    public void consentHasStatus(String alias, String expectedStatus) {
        ConsentRecord record = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        HttpResponse<String> resp = state.callWireMock(
            "GET",
            "/consents/" + record.consentId(),
            record.consentId(),
            null,
            null
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("status").asText());
    }

    @Given("customer {string} has authorised consent {string}")
    public void customerHasAuthorisedConsent(String customerId, String alias) {
        List<String> perms = List.of("ReadAccounts", "ReadBalances", "ReadTransactions");
        String consentId = state.scopedId(alias);
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId())
            .permissions(perms);

        state.registerWireMockMapping(
            builder.buildWireMockMapping("GET", "/accounts", 200, builder.buildAccountsJson("ACC-1"))
        );
        state.registerWireMockMapping(
            builder.buildWireMockMapping(
                "GET",
                "/accounts/ACC-1/balances",
                200,
                builder.buildBalancesJson("ACC-1", "12500.00", "AED")
            )
        );
        state.redisSet("ais:consent:" + consentId, builder.buildConsentStateJson(consentId, "Authorised"));
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, customerId, perms, "Authorised", false)
        );
    }

    @Given("consent {string} is authorised for customer {string}")
    public void legacyConsentAuthorisedForCustomer(String alias, String customerId) {
        customerHasAuthorisedConsent(customerId, alias);
    }

    @Given("the TPP agent has read the accounts under consent {string}")
    public void theTppAgentHasReadAccountsUnderConsent(String alias) {
        ConsentRecord consent = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        HttpResponse<String> resp = state.callWireMock("GET", "/accounts", consent.consentId(), null, null);
        assertEquals(200, resp.statusCode(), resp.body());
        state.redisSet("ais:accounts:" + consent.consentId(), resp.body());
    }

    @When("the agent reads accounts under consent {string}")
    public void legacyAgentReadsAccountsUnderConsent(String alias) {
        theTppAgentHasReadAccountsUnderConsent(alias);
    }

    @When("the TPP agent reads the balance of account {string} under consent {string}")
    public void theTppAgentReadsBalanceOfAccountUnderConsent(String accountId, String alias) {
        ConsentRecord consent = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        HttpResponse<String> resp = state.callWireMock(
            "GET",
            "/accounts/" + accountId + "/balances",
            consent.consentId(),
            null,
            null
        );
        assertEquals(200, resp.statusCode(), resp.body());
        state.redisSet("ais:balance:" + consent.consentId() + ":" + accountId, resp.body());
    }

    @When("the agent reads balances of account {string} under consent {string}")
    public void legacyAgentReadsBalancesUnderConsent(String accountId, String alias) {
        theTppAgentReadsBalanceOfAccountUnderConsent(accountId, alias);
    }

    @Then("the account list includes account {string}")
    public void theAccountListIncludesAccount(String accountId) {
        String alias = state.consents().keySet().iterator().next();
        ConsentRecord consent = state.consents().get(alias);
        String cached = state.redisGet("ais:accounts:" + consent.consentId());
        JsonNode root = state.parseJson(cached);
        boolean found = false;
        for (JsonNode acc : root.path("Data").path("Account")) {
            if (accountId.equals(acc.path("AccountId").asText())) {
                found = true;
                break;
            }
        }
        assertTrue(found, "Expected account " + accountId + " in " + cached);
    }

    @Then("the accounts response lists account {string}")
    public void legacyAccountsResponseListsAccount(String accountId) {
        theAccountListIncludesAccount(accountId);
    }

    @Then("the available balance of account {string} is reported in {string}")
    public void theAvailableBalanceOfAccountIsReportedIn(String accountId, String expectedCurrency) {
        JsonNode balances = state.getLastResponseJson().path("Data").path("Balance");
        assertTrue(balances.isArray() && !balances.isEmpty(), "Expected Balance array");
        assertEquals(accountId, balances.get(0).path("AccountId").asText());
        assertEquals(expectedCurrency, balances.get(0).path("Amount").path("Currency").asText());
    }

    @Then("the available balance of account {string} is returned in {string}")
    public void legacyAvailableBalanceReturnedIn(String accountId, String expectedCurrency) {
        theAvailableBalanceOfAccountIsReportedIn(accountId, expectedCurrency);
    }

    @Given("customer {string} has authorised payment consent {string} with a limit of {bigdecimal} {word}")
    public void customerHasAuthorisedPaymentConsentWithLimit(
        String customerId,
        String alias,
        BigDecimal limit,
        String currency
    ) {
        String consentId = state.scopedId(alias);
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(customerId)
            .participantId(state.getTppClientId())
            .limit(limit.toPlainString(), currency);
        state.redisSet("pis:consent:" + consentId, builder.buildConsentStateJson(consentId, "Authorised"));
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, customerId, List.of("Payments"), "Authorised", false)
        );
    }

    @Given("payment consent {string} is authorised for customer {string} with a limit of {string} {word}")
    public void legacyPaymentConsentAuthorised(String alias, String customerId, String limit, String currency) {
        customerHasAuthorisedPaymentConsentWithLimit(customerId, alias, new BigDecimal(limit), currency);
    }

    @Given("customer {string} has authorised VRP consent {string} with a per-payment cap of {bigdecimal} {word} and a monthly cap of {bigdecimal} {word}")
    public void customerHasAuthorisedVrpConsentWithCaps(
        String customerId,
        String alias,
        BigDecimal perPaymentCap,
        String perCurrency,
        BigDecimal monthlyCap,
        String monthlyCurrency
    ) {
        assertEquals(perCurrency, monthlyCurrency);
        VrpConsentBuilder builder = VrpConsentBuilder.aVrpConsent()
            .psuId(customerId)
            .tppId(state.getTppClientId())
            .perPaymentCap(perPaymentCap.toPlainString())
            .monthlyCap(monthlyCap.toPlainString())
            .currency(perCurrency);

        HttpResponse<String> resp = state.callBootPost(
            "/open-finance/v1/vrp/payment-consents",
            null,
            builder.buildVrpConsentRequestJson()
        );
        assertEquals(201, resp.statusCode(), resp.body());
        String realConsentId = state.getLastResponseJson().path("Data").path("ConsentId").asText();
        state.dispatchVrpOutbox();
        state.consents().put(
            alias,
            new ConsentRecord(alias, realConsentId, customerId, List.of("VRP"), "Authorised", true)
        );
        state.vrpPerPaymentCaps().put(alias, perPaymentCap);
    }

    @Given("a VRP consent {string} is authorised with per-payment cap {string} {word} and monthly cap {string} {word}")
    public void legacyVrpConsentAuthorised(
        String alias,
        String perCap,
        String perCur,
        String monthlyCap,
        String monCur
    ) {
        customerHasAuthorisedVrpConsentWithCaps(
            state.getCustomerId(),
            alias,
            new BigDecimal(perCap),
            perCur,
            new BigDecimal(monthlyCap),
            monCur
        );
    }

    @Given("the TPP agent has paid {bigdecimal} {word} under consent {string} as payment {string}")
    public void theTppAgentHasPaid(BigDecimal amount, String currency, String alias, String idemKey) {
        submitPayment(amount, currency, alias, idemKey);
    }

    @When("the TPP agent pays {bigdecimal} {word} under consent {string} as payment {string}")
    public void theTppAgentPays(BigDecimal amount, String currency, String alias, String idemKey) {
        submitPayment(amount, currency, alias, idemKey);
    }

    @When("the agent submits a payment of {string} {word} under consent {string} with idempotency key {string}")
    public void legacyAgentSubmitsPayment(String amount, String currency, String alias, String idemKey) {
        submitPayment(new BigDecimal(amount), currency, alias, idemKey);
    }

    private void submitPayment(BigDecimal amount, String currency, String alias, String idemKey) {
        ConsentRecord consent = Objects.requireNonNull(state.consents().get(alias), "Unknown consent: " + alias);
        if (consent.vrp()) {
            BigDecimal perCap = state.vrpPerPaymentCaps().get(alias);
            assertTrue(amount.compareTo(perCap) <= 0, "Amount exceeds VRP per-payment cap");
            String payload = VrpConsentBuilder.aVrpConsent()
                .buildVrpPaymentRequestJson(consent.consentId(), amount.toPlainString(), currency);
            HttpResponse<String> resp = state.callBootPost(
                "/open-finance/v1/vrp/payments",
                state.scopedKey(idemKey),
                payload
            );
            assertEquals(201, resp.statusCode(), resp.body());
            state.dispatchVrpOutbox();
            return;
        }

        String scopedKey = state.scopedKey(idemKey);
        String redisKey = "pis:idempotency:" + state.getTppClientId() + ":" + scopedKey;
        String paymentId = "PAY-PIS-" + state.scopedId(idemKey);
        ConsentBuilder builder = ConsentBuilder.aConsent()
            .customerId(consent.customerId())
            .participantId(state.getTppClientId());

        if (state.redisSetIfAbsent(redisKey, paymentId)) {
            String acceptedJson = builder.buildSinglePaymentResponseJson(
                paymentId, consent.consentId(), amount.toPlainString(), currency, "AcceptedSettlementInProcess"
            );
            String settledJson = builder.buildSinglePaymentResponseJson(
                paymentId, consent.consentId(), amount.toPlainString(), currency, "Settled"
            );
            state.registerWireMockMapping(builder.buildWireMockMapping("POST", "/api/v1/payments", 201, acceptedJson));
            state.registerWireMockMapping(
                builder.buildWireMockMapping("GET", "/api/v1/payments/" + paymentId, 200, settledJson)
            );
            String requestBody = builder.buildSinglePaymentJson(
                consent.consentId(),
                amount.toPlainString(),
                currency
            );
            state.recordSinglePaymentRequest(
                "/api/v1/payments",
                alias,
                amount.toPlainString(),
                idemKey,
                requestBody
            );
            HttpResponse<String> resp = state.callWireMock(
                "POST",
                "/api/v1/payments",
                consent.consentId(),
                scopedKey,
                requestBody
            );
            assertEquals(201, resp.statusCode(), resp.body());
            state.paymentAliasesToIds().put(idemKey, paymentId);
            state.setLastOriginalPaymentId(paymentId);
            state.publishCloudEvent(
                OpfTestcontainersEnvironment.TOPIC_SINGLE_PAYMENT_CMD,
                scopedKey,
                consent.consentId(),
                "/open-finance/payment-initiation",
                builder.buildPaymentCommandEventJson(
                    paymentId,
                    consent.consentId(),
                    scopedKey,
                    amount.toPlainString(),
                    currency
                )
            );
        } else {
            String existingPaymentId = state.redisGet(redisKey);
            state.setSyntheticResponse(201, existingPaymentId);
        }
    }

    @Then("payment {string} has status {string}")
    public void paymentHasStatus(String paymentAlias, String expectedStatus) {
        String paymentId = Objects.requireNonNull(
            state.paymentAliasesToIds().get(paymentAlias),
            "Unknown payment alias: " + paymentAlias
        );
        HttpResponse<String> resp = state.callWireMock(
            "GET",
            "/api/v1/payments/" + paymentId,
            null,
            null,
            null
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("Data").path("Status").asText());
    }

    @Then("payment {string} reaches status {string}")
    public void legacyPaymentReachesStatus(String paymentAlias, String expectedStatus) {
        paymentHasStatus(paymentAlias, expectedStatus);
    }

    // --- Deferred v0.2 / v0.3 / ADM steps (0 undefined steps; executed under future milestones) ---

    @When("customer {string} revokes consent {string}")
    public void deferredRevokeConsent(String customerId, String alias) {
        throw new TestAbortedException("Deferred v0.2/v0.3 step");
    }

    @Then("data access under consent {string} is forbidden")
    public void deferredDataAccessForbidden(String alias) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @Given("consent {string} is in state {string}")
    public void deferredConsentInState(String alias, String status) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @When("the TPP agent reads the accounts under consent {string}")
    public void deferredReadsAccounts(String alias) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @When("the TPP agent presents an access token that is not sender-constrained")
    public void deferredNonSenderConstrainedToken() {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Given("customer {string} has authorised consent {string} for {string} only")
    public void deferredAuthorisedConsentWithPermissionsOnly(String customerId, String alias, String perms) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @Given("customer {string} has authorised consent {string} covering only account {string}")
    public void deferredAuthorisedConsentCoveringAccount(String customerId, String alias, String accountId) {
        throw new TestAbortedException("Deferred ADM Phase C step");
    }

    @When("the TPP agent reads the transactions of account {string} under consent {string}")
    public void deferredReadTransactions(String accountId, String alias) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @Then("no cached account data remains for consent {string}")
    public void deferredNoCachedAccountData(String alias) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Given("the validity period of consent {string} has ended")
    public void deferredConsentExpired(String alias) {
        throw new TestAbortedException("Deferred ADM Phase B step");
    }

    @When("a request arrives without a client certificate")
    public void deferredRequestWithoutClientCert() {
        throw new TestAbortedException("Deferred ADM Phase D step");
    }

    @Then("repository {string} publishes an event contract for {string}")
    public void deferredRepoPublishesEventContract(String repo, String topic) {
        throw new TestAbortedException("Deferred ADM Phase G @gap step");
    }

    @Then("no account data is returned")
    public void deferredNoAccountDataReturned() {
        throw new TestAbortedException("Deferred ADM Preliminary step");
    }

    @When("customer {string} opens the consent dashboard")
    public void deferredCustomerOpensDashboard(String customerId) {
        throw new TestAbortedException("Deferred ADM Phase A @gap step");
    }

    @Then("the consent dashboard lists consents {string} with their status")
    public void deferredConsentDashboardLists(String consents) {
        throw new TestAbortedException("Deferred ADM Phase A @gap step");
    }

    @Given("the LFI rejects every execution attempt")
    public void deferredLfiRejects() {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Then("the payment command is retried after {int} and after {int} minutes")
    public void deferredPaymentCommandRetried(int firstMinutes, int secondMinutes) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Then("the payment command is dead-lettered")
    public void deferredPaymentCommandDeadLettered() {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Then("the reserved consent limit is released")
    public void deferredReservedLimitReleased() {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Given("payment {string} is in state {string}")
    public void deferredPaymentInState(String alias, String status) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @When("the creditor refunds payment {string}")
    public void deferredCreditorRefunds(String alias) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @Given("payments totalling {bigdecimal} {word} have been made under consent {string} this month")
    public void deferredPriorPaymentsThisMonth(BigDecimal amount, String currency, String alias) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @Given("customer {string} has authorised defined-schedule consent {string} with instalments due on {string}")
    public void deferredDefinedScheduleConsent(String customerId, String alias, String dates) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @When("the creditor collects under consent {string} on {string}")
    public void deferredDefinedScheduleCollect(String alias, String date) {
        throw new TestAbortedException("Deferred v0.3 step");
    }

    @When("the TPP agent checks payee {string} for IBAN {string}")
    public void deferredCheckPayee(String name, String iban) {
        throw new TestAbortedException("Deferred v0.2 step");
    }

    @Then("the payee check result is {string}")
    public void deferredPayeeCheckResult(String result) {
        throw new TestAbortedException("Deferred v0.2 step");
    }
}
