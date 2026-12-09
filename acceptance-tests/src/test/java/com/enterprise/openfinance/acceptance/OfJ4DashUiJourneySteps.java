package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.acceptance.OpfScenarioState.CapturedCloudEvent;
import com.enterprise.openfinance.acceptance.OpfScenarioState.ConsentRecord;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cucumber.java.After;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Locked user-level acceptance step definitions for OPF MVP-4 (OF-J4-DASH-UI).
 * Exercises real browser OIDC PKCE sign-in, tenant consent isolation, desktop/mobile
 * live KPIs with zero critical WCAG 2.2 AA violations (axe), in-UI VRP payments within
 * per-payment/monthly caps, and UI consent revocation blocking subsequent DPoP calls.
 */
public class OfJ4DashUiJourneySteps {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OpfScenarioState state;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    private Process driverProcess;
    private BufferedWriter driverIn;
    private BufferedReader driverOut;

    private String uiBaseUrl;
    private String apiBaseUrl;
    private String oidcIssuerUrl;
    private String lastRedirectUrl;
    private String otherCustomerConsentId;
    private String lastPayConsentAlias;
    private JsonNode lastViewportResults;
    private JsonNode lastApiKpis;
    private JsonNode lastPayResult;
    private JsonNode lastRevokeResult;

    public OfJ4DashUiJourneySteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @After
    public void closeBrowserDriver() {
        if (driverProcess != null) {
            try {
                if (driverIn != null) {
                    driverIn.write("{\"cmd\":\"close\"}\n");
                    driverIn.flush();
                }
                driverProcess.waitFor(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // ignore teardown noise
            } finally {
                driverProcess.destroyForcibly();
                driverProcess = null;
                driverIn = null;
                driverOut = null;
            }
        }
    }

    @Given("the {string} acceptance stack with the OPF Dashboard UI and local OIDC issuer is running")
    public void acceptanceStackWithUiAndOidcIsRunning(String family) throws Exception {
        assertEquals("OPF", family);
        OpfTestcontainersEnvironment.ensureStarted();

        this.apiBaseUrl = firstNonBlank(
            System.getProperty("opf.api.baseUrl"),
            System.getenv("OPF_API_BASE_URL"),
            state.bootBaseUrl()
        );
        this.uiBaseUrl = firstNonBlank(
            System.getProperty("opf.ui.baseUrl"),
            System.getenv("OPF_UI_BASE_URL")
        );
        this.oidcIssuerUrl = firstNonBlank(
            System.getProperty("opf.oidc.issuerUrl"),
            System.getenv("OPF_OIDC_ISSUER_URL")
        );

        assertFalse(this.uiBaseUrl.isBlank(), "OPF Dashboard UI base URL (opf.ui.baseUrl / OPF_UI_BASE_URL) is required");
        assertFalse(this.oidcIssuerUrl.isBlank(), "OPF OIDC issuer URL (opf.oidc.issuerUrl / OPF_OIDC_ISSUER_URL) is required");

        HttpResponse<String> health = httpClient.send(
            HttpRequest.newBuilder(URI.create(apiBaseUrl + "/actuator/health")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, health.statusCode(), health.body());
        assertTrue(health.body().contains("\"UP\""), health.body());

        HttpResponse<String> discovery = httpClient.send(
            HttpRequest.newBuilder(URI.create(oidcIssuerUrl + "/.well-known/openid-configuration")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, discovery.statusCode(), discovery.body());
        JsonNode discJson = MAPPER.readTree(discovery.body());
        assertFalse(discJson.path("authorization_endpoint").asText("").isBlank(), "OIDC discovery missing authorization_endpoint");
        assertTrue(discovery.body().contains("S256"), "OIDC discovery must advertise PKCE S256 support");

        HttpResponse<String> uiResp = httpClient.send(
            HttpRequest.newBuilder(URI.create(uiBaseUrl + "/")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, uiResp.statusCode(), "Dashboard UI failed to respond 200 at " + uiBaseUrl);
    }

    @Given("customer {string} has authorised VRP consent {string} with limit {bigdecimal} {word}")
    public void customerHasAuthorisedVrpConsentWithLimit(
        String customerId,
        String alias,
        BigDecimal monthlyLimit,
        String currency
    ) {
        String isolationCustomer = "cust-001".equals(customerId) ? "cust-002" : "cust-001";
        this.otherCustomerConsentId = createAndStoreVrpConsent(isolationCustomer, alias + "-OTHER", monthlyLimit, monthlyLimit, currency).consentId();
        createAndStoreVrpConsent(customerId, alias, monthlyLimit, monthlyLimit, currency);
        state.setCustomerAndLfi(customerId, state.getLfiId());
    }

    @Given("customer {string} has an authenticated OIDC session in the OPF Dashboard")
    public void customerHasAuthenticatedOidcSession(String customerId) throws Exception {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "login_full");
        req.put("uiBaseUrl", uiBaseUrl);
        req.put("oidcIssuerUrl", oidcIssuerUrl);
        req.put("username", customerId);
        req.put("password", resolveTestPassword(customerId));
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), "UI OIDC login failed: " + res);
    }

    @Given("customer {string} has authorised VRP consent {string} visible in the OPF Dashboard")
    public void customerHasAuthorisedVrpConsentVisibleInUi(String customerId, String alias) throws Exception {
        ConsentRecord rec = createAndStoreVrpConsent(customerId, alias, new BigDecimal("500.00"), new BigDecimal("1000.00"), "AED");
        customerHasAuthenticatedOidcSession(customerId);
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "get_dashboard_snapshot");
        req.put("consentId", rec.consentId());
        JsonNode snap = sendDriverCommand(req);
        assertTrue(snap.path("ok").asBoolean(false), snap.toString());
        assertFalse(snap.path("targetRow").isMissingNode() || snap.path("targetRow").isNull(),
            "Consent " + rec.consentId() + " not visible in Dashboard UI: " + snap);
    }

    @When("a visitor with no session opens the OPF Dashboard")
    public void visitorWithNoSessionOpensDashboard() throws Exception {
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "open_unauthenticated");
        req.put("uiBaseUrl", uiBaseUrl);
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), res.toString());
        this.lastRedirectUrl = res.path("currentUrl").asText("");
    }

    @Then("the visitor is redirected to the OIDC sign-in with PKCE")
    public void visitorIsRedirectedToOidcSignInWithPkce() {
        assertNotNull(lastRedirectUrl);
        assertTrue(lastRedirectUrl.startsWith(oidcIssuerUrl + "/oauth2/authorize"),
            "Expected redirect to OIDC authorize endpoint " + oidcIssuerUrl + "/oauth2/authorize, got " + lastRedirectUrl);
        Map<String, String> query = parseQuery(URI.create(lastRedirectUrl).getRawQuery());
        assertEquals("code", query.get("response_type"), "Expected response_type=code in " + lastRedirectUrl);
        assertEquals("S256", query.get("code_challenge_method"), "Expected code_challenge_method=S256 in " + lastRedirectUrl);
        assertTrue(query.getOrDefault("code_challenge", "").length() >= 43, "Missing valid PKCE code_challenge");
        assertFalse(query.getOrDefault("state", "").isBlank(), "Missing OIDC state parameter");
    }

    @Then("after signing in as {string} consent {string} is listed")
    public void afterSigningInConsentIsListed(String customerId, String alias) throws Exception {
        ConsentRecord rec = state.consents().get(alias);
        assertNotNull(rec, "Missing consent alias " + alias);
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "submit_login");
        req.put("uiBaseUrl", uiBaseUrl);
        req.put("oidcIssuerUrl", oidcIssuerUrl);
        req.put("username", customerId);
        req.put("password", resolveTestPassword(customerId));
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), "Sign-in failed: " + res);
        String bodyText = res.path("bodyText").asText("");
        assertTrue(bodyText.contains(rec.consentId()),
            "Expected consent " + rec.consentId() + " in dashboard DOM for " + customerId + ", got: " + bodyText);
    }

    @Then("no consent of another customer is listed")
    public void noConsentOfAnotherCustomerIsListed() throws Exception {
        assertNotNull(otherCustomerConsentId, "Expected isolation consent fixture for another customer");
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "get_dashboard_snapshot");
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), res.toString());
        assertFalse(res.path("bodyText").asText("").contains(otherCustomerConsentId),
            "Cross-customer consent leaked in DOM: " + otherCustomerConsentId);
    }

    @When("customer {string} opens the OPF Dashboard at desktop {string} and mobile {string} viewports")
    public void customerOpensDashboardAtDesktopAndMobileViewports(
        String customerId,
        String desktopSpec,
        String mobileSpec
    ) throws Exception {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "check_viewports_and_axe");
        req.put("uiBaseUrl", uiBaseUrl);
        ArrayNode vps = req.putArray("viewports");
        vps.add(parseViewport(desktopSpec));
        vps.add(parseViewport(mobileSpec));
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), "Viewport/axe check failed: " + res);
        this.lastViewportResults = res.path("results");
        this.lastApiKpis = res.path("apiKpis");
    }

    @Then("the Dashboard displays live consent volume, revocation rate and payment telemetry from the API")
    public void dashboardDisplaysLiveKpisFromApi() {
        assertNotNull(lastViewportResults);
        assertEquals(2, lastViewportResults.size(), lastViewportResults.toString());
        assertNotNull(lastApiKpis);
        assertFalse(lastApiKpis.isNull() || lastApiKpis.isMissingNode(),
            "Expected live GET /open-finance/v1/dashboard/kpis response from authenticated browser session");

        String expectedTotalConsents = String.valueOf(lastApiKpis.path("totalConsents").asInt());
        String expectedTotalPayments = String.valueOf(lastApiKpis.path("totalPayments").asInt());

        for (JsonNode vp : lastViewportResults) {
            int scrollWidth = vp.path("scrollWidth").asInt();
            int innerWidth = vp.path("innerWidth").asInt();
            assertTrue(scrollWidth <= innerWidth,
                "Horizontal overflow at " + vp.path("viewport").asText() + ": " + scrollWidth + " > " + innerWidth);
            JsonNode kpis = vp.path("kpis");
            assertTrue(kpis.path("consentVolume").asText("").contains(expectedTotalConsents),
                "Consent volume KPI mismatch at " + vp + " vs API " + lastApiKpis);
            assertFalse(kpis.path("revocationRate").asText("").isBlank(), "Missing revocation rate KPI");
            assertTrue(kpis.path("paymentTelemetry").asText("").contains(expectedTotalPayments),
                "Payment telemetry KPI mismatch at " + vp + " vs API " + lastApiKpis);
        }
    }

    @Then("automated WCAG 2.2 AA accessibility checks pass with zero critical violations")
    public void wcagChecksPassWithZeroCriticalViolations() {
        assertNotNull(lastViewportResults);
        for (JsonNode vp : lastViewportResults) {
            assertEquals(0, vp.path("criticalCount").asInt(-1),
                "Critical axe WCAG 2.2 AA violations at " + vp.path("viewport").asText() + ": " + vp.path("criticalIds"));
        }
    }

    @When("customer {string} pays {bigdecimal} {word} to {string} in the Dashboard payment screen under consent {string}")
    public void customerPaysInDashboardScreen(
        String customerId,
        BigDecimal amount,
        String currency,
        String payeeName,
        String alias
    ) throws Exception {
        assertEquals("AED", currency);
        ConsentRecord rec = state.consents().get(alias);
        assertNotNull(rec, "Missing consent alias " + alias);
        this.lastPayConsentAlias = alias;

        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "pay_in_ui");
        req.put("consentId", rec.consentId());
        req.put("amount", amount.toPlainString());
        req.put("payeeName", payeeName);
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), "Dashboard payment action failed: " + res);
        this.lastPayResult = res;
        if ("Accepted".equalsIgnoreCase(res.path("paymentStatus").asText(""))) {
            state.dispatchVrpOutbox();
        }
    }

    @Then("the payment is shown with status {string}")
    public void paymentIsShownWithStatus(String expectedStatus) {
        assertNotNull(lastPayResult);
        assertEquals(expectedStatus, lastPayResult.path("paymentStatus").asText(""), lastPayResult.toString());
    }

    @Then("the remaining monthly cap of consent {string} is shown as {bigdecimal} {word}")
    public void remainingMonthlyCapIsShownAs(String alias, BigDecimal expectedRemaining, String currency) throws Exception {
        ConsentRecord rec = state.consents().get(alias);
        assertNotNull(rec, "Missing consent alias " + alias);
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "get_dashboard_snapshot");
        req.put("consentId", rec.consentId());
        JsonNode snap = sendDriverCommand(req);
        String rowText = snap.path("targetRow").path("text").asText("");
        String expectedFormatted = expectedRemaining.setScale(2, RoundingMode.HALF_UP) + " " + currency;
        assertTrue(rowText.contains(expectedFormatted),
            "Expected remaining monthly cap '" + expectedFormatted + "' in row: " + rowText);
    }

    @Then("the Dashboard shows that the payment exceeds the cap")
    public void dashboardShowsPaymentExceedsCap() {
        assertNotNull(lastPayResult);
        String alert = lastPayResult.path("alertText").asText("").toLowerCase();
        assertTrue(alert.contains("exceed") || alert.contains("cap") || alert.contains("limit"),
            "Expected visible cap-exceeded alert in UI, got: " + lastPayResult);
    }

    @When("customer {string} revokes consent {string} in the OPF Dashboard UI")
    public void customerRevokesConsentInUi(String customerId, String alias) throws Exception {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        ConsentRecord rec = state.consents().get(alias);
        assertNotNull(rec, "Missing consent alias " + alias);
        ObjectNode req = MAPPER.createObjectNode();
        req.put("cmd", "revoke_in_ui");
        req.put("consentId", rec.consentId());
        JsonNode res = sendDriverCommand(req);
        assertTrue(res.path("ok").asBoolean(false), "Dashboard revoke failed: " + res);
        this.lastRevokeResult = res;
        state.dispatchVrpOutbox();
    }

    @Then("the Dashboard displays consent {string} with status {string}")
    public void dashboardDisplaysConsentWithStatus(String alias, String expectedStatus) {
        assertNotNull(lastRevokeResult);
        String badge = lastRevokeResult.path("targetRow").path("status").asText("");
        assertEquals(expectedStatus, badge, "Expected consent status badge " + expectedStatus + ", got: " + lastRevokeResult);
    }

    @Then("an event {string} is emitted with {string} set to {string}")
    public void anEventIsEmittedWithFieldSetTo(String topic, String field, String expectedValue) {
        List<CapturedCloudEvent> events = state.pollKafkaForTopic(topic, Duration.ofSeconds(10));
        assertFalse(events.isEmpty(), "Expected CloudEvent on Kafka topic " + topic);
        CapturedCloudEvent latest = events.get(events.size() - 1);
        OpfScenarioState.assertCloudEventsHeaders(latest, topic);
        JsonNode payload = state.parseJson(latest.payloadJson());
        assertEquals(expectedValue, payload.path(field).asText(""), "Payload mismatch: " + latest.payloadJson());
    }

    @Then("a subsequent TPP payment under {string} with valid DPoP is forbidden with {int}")
    public void subsequentTppPaymentUnderConsentWithValidDpopIsForbidden(String alias, int expectedStatus) {
        ConsentRecord rec = state.consents().get(alias);
        assertNotNull(rec, "Missing consent alias " + alias);
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("ConsentId", rec.consentId());
        ObjectNode amt = data.putObject("InstructedAmount");
        amt.put("Amount", "50.00");
        amt.put("Currency", "AED");
        data.put("PayeeName", "Fatima Al Zahra");
        HttpResponse<String> resp = state.callBootPost(
            "/open-finance/v1/vrp/payments",
            state.scopedKey("J4-AFTER-REVOKE-" + alias),
            root.toString()
        );
        assertEquals(expectedStatus, resp.statusCode(), resp.body());
    }

    private ConsentRecord createAndStoreVrpConsent(
        String customerId,
        String alias,
        BigDecimal perPaymentCap,
        BigDecimal monthlyCap,
        String currency
    ) {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        String body = VrpConsentBuilder.aVrpConsent()
            .psuId(customerId)
            .tppId(state.getTppClientId())
            .perPaymentCap(perPaymentCap.toPlainString())
            .monthlyCap(monthlyCap.toPlainString())
            .currency(currency)
            .buildVrpConsentRequestJson();

        HttpResponse<String> resp = state.callBootPost("/open-finance/v1/vrp/payment-consents", null, body);
        assertEquals(201, resp.statusCode(), resp.body());
        JsonNode data = state.getLastResponseJson().path("Data");
        String consentId = data.path("ConsentId").asText();
        assertFalse(consentId.isBlank(), resp.body());
        state.dispatchVrpOutbox();
        ConsentRecord rec = new ConsentRecord(alias, consentId, customerId, List.of("VRP"), "Authorised", true);
        state.consents().put(alias, rec);
        return rec;
    }

    private JsonNode sendDriverCommand(ObjectNode cmd) throws Exception {
        ensureDriverStarted();
        driverIn.write(cmd.toString());
        driverIn.newLine();
        driverIn.flush();
        String line = driverOut.readLine();
        assertNotNull(line, "Playwright driver terminated unexpectedly");
        return MAPPER.readTree(line);
    }

    private void ensureDriverStarted() throws Exception {
        if (driverProcess != null && driverProcess.isAlive()) {
            return;
        }
        Path driverPath = resolveDriverScript();
        ProcessBuilder pb = new ProcessBuilder("node", driverPath.toAbsolutePath().toString());
        pb.directory(driverPath.getParent().toFile());
        driverProcess = pb.start();
        driverIn = new BufferedWriter(new OutputStreamWriter(driverProcess.getOutputStream(), StandardCharsets.UTF_8));
        driverOut = new BufferedReader(new InputStreamReader(driverProcess.getInputStream(), StandardCharsets.UTF_8));
    }

    private static Path resolveDriverScript() {
        String override = System.getProperty("opf.playwright.driver");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        Path direct = Path.of("e2e", "of_j4_dash_ui_driver.mjs");
        if (Files.exists(direct)) {
            return direct;
        }
        Path nested = Path.of("acceptance-tests", "e2e", "of_j4_dash_ui_driver.mjs");
        if (Files.exists(nested)) {
            return nested;
        }
        throw new IllegalStateException("Cannot locate acceptance-tests/e2e/of_j4_dash_ui_driver.mjs");
    }

    private static ObjectNode parseViewport(String spec) {
        String[] parts = spec.split("x");
        assertEquals(2, parts.length, "Expected WxH viewport, got: " + spec);
        ObjectNode node = MAPPER.createObjectNode();
        node.put("width", Integer.parseInt(parts[0].trim()));
        node.put("height", Integer.parseInt(parts[1].trim()));
        return node;
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return out;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                out.put(k, v);
            }
        }
        return out;
    }

    private static String resolveTestPassword(String customerId) {
        String val = firstNonBlank(
            System.getProperty("opf.ui.testUserPassword"),
            System.getenv("OPF_UI_TEST_USER_PASSWORD")
        );
        assertFalse(val.isBlank(), "OPF_UI_TEST_USER_PASSWORD / opf.ui.testUserPassword required for customer " + customerId);
        return val;
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) {
                return c.trim();
            }
        }
        return "";
    }
}
