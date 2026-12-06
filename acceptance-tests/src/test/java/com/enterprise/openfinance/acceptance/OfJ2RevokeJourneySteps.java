package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.openfinance.acceptance.OpfScenarioState.CapturedCloudEvent;
import com.enterprise.openfinance.acceptance.OpfScenarioState.ConsentRecord;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Locked user-level acceptance step definitions for OPF MVP-2 (OF-J2-REVOKE).
 * Exercises real Spring Boot HTTP endpoints (/consents, /consents/{id}/authorise,
 * /consents/{id}/reject, PATCH /consents/{id}/revoke, /accounts, /accounts/{id}/transactions),
 * PostgreSQL + Flyway, Redis cache eviction & DPoP replay fencing, and Kafka evt.of.consent.v1.
 */
public class OfJ2RevokeJourneySteps {

    private static final String AIS_SCOPES = "consents:write consents:read accounts:read";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ECKey UNBOUND_EC_KEY = generateEphemeralEcKey();

    private final OpfScenarioState state;
    private final Map<String, String> capturedDpopProofsByJtiAlias = new HashMap<>();
    private final Map<String, String> tokensByJtiAlias = new HashMap<>();

    public OfJ2RevokeJourneySteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("TPP {string} is registered with role {string} and bound DPoP key")
    public void tppIsRegisteredWithBoundDpopKey(String tppId, String role) {
        state.setTpp(tppId, role);
        assertFalse(VrpConsentBuilder.dpopJwkThumbprint().isBlank(), "Bound DPoP key thumbprint missing");
    }

    @Given("TPP {string} has requested AIS consent {string} for {string} valid for {int} days")
    public void tppHasRequestedAisConsent(String tppId, String alias, String csvPermissions, int validDays) {
        state.setTpp(tppId, "BDSP");
        List<String> perms = parsePermissions(csvPermissions);
        createAisConsent(alias, perms, Instant.now().plus(Duration.ofDays(validDays)), "AwaitingAuthorisation");
    }

    @Given("customer {string} has authorised AIS consent {string}")
    public void customerHasAuthorisedAisConsent(String customerId, String alias) {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        authoriseAisConsent(alias, customerId);
    }

    @Given("customer {string} has authorised AIS consent {string} for {string} only")
    public void customerHasAuthorisedAisConsentForOnly(String customerId, String alias, String csvPermissions) {
        state.setCustomerAndLfi(customerId, state.getLfiId());
        List<String> perms = parsePermissions(csvPermissions);
        createAisConsent(alias, perms, Instant.now().plus(Duration.ofDays(90)), "AwaitingAuthorisation");
        authoriseAisConsent(alias, customerId);
    }

    @Given("AIS consent {string} is persisted in state {string}")
    public void aisConsentIsPersistedInState(String alias, String desiredState) throws Exception {
        List<String> perms = List.of("ReadAccounts", "ReadBalances", "ReadTransactions");
        switch (desiredState) {
            case "Expired" -> {
                Instant shortExpiry = Instant.now().plusMillis(1400);
                createAisConsent(alias, perms, shortExpiry, "AwaitingAuthorisation");
                authoriseAisConsent(alias, state.getCustomerId());
                long remainingMs = Duration.between(Instant.now(), shortExpiry).toMillis();
                if (remainingMs > -150) {
                    Thread.sleep(Math.max(150L, remainingMs + 200L));
                }
            }
            case "Rejected" -> {
                createAisConsent(alias, perms, Instant.now().plus(Duration.ofDays(30)), "AwaitingAuthorisation");
                ConsentRecord rec = requireConsent(alias);
                ObjectNode body = MAPPER.createObjectNode();
                body.put("reason", "CustomerRejected");
                body.put("psuId", state.getCustomerId());
                HttpResponse<String> resp = sendBootWithValidDpop(
                    "POST",
                    "/consents/" + rec.consentId() + "/reject",
                    null,
                    null,
                    body.toString()
                );
                assertEquals(200, resp.statusCode(), resp.body());
                state.consents().put(
                    alias,
                    new ConsentRecord(alias, rec.consentId(), rec.customerId(), perms, "Rejected", false)
                );
            }
            case "AwaitingAuthorisation" ->
                createAisConsent(alias, perms, Instant.now().plus(Duration.ofDays(30)), "AwaitingAuthorisation");
            default -> throw new IllegalArgumentException("Unsupported AIS consent state: " + desiredState);
        }
    }

    @Given("the TPP agent has read the accounts under AIS consent {string} with valid DPoP")
    @When("the TPP agent reads the accounts under AIS consent {string} with valid DPoP")
    public void tppReadsAccountsUnderAisConsentWithValidDpop(String alias) {
        ConsentRecord rec = requireConsent(alias);
        HttpResponse<String> resp = sendBootWithValidDpop("GET", "/accounts", rec.consentId(), null, null);
        if (resp.statusCode() == 200) {
            JsonNode accounts = state.getLastResponseJson().path("Data").path("Account");
            assertTrue(accounts.isArray() && !accounts.isEmpty(), "Expected consented accounts array: " + resp.body());
        }
    }

    @Given("the TPP agent has read the accounts under AIS consent {string} using DPoP jti {string}")
    public void tppReadsAccountsUsingDpopJti(String alias, String jtiAlias) {
        ConsentRecord rec = requireConsent(alias);
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String htu = state.bootBaseUrl() + "/accounts";
        String jtiValue = state.scopedKey(jtiAlias);
        String dpopProof = signCustomDpopProof(
            VrpConsentBuilder.issueDpopProof("GET", htu, token),
            token,
            "GET",
            htu,
            jtiValue,
            false
        );
        capturedDpopProofsByJtiAlias.put(jtiAlias, dpopProof);
        tokensByJtiAlias.put(jtiAlias, token);
        HttpResponse<String> resp = executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, dpopProof);
        assertEquals(200, resp.statusCode(), resp.body());
    }

    @When("the TPP agent reads the accounts under AIS consent {string} replaying DPoP jti {string}")
    public void tppReadsAccountsReplayingDpopJti(String alias, String jtiAlias) {
        ConsentRecord rec = requireConsent(alias);
        String dpopProof = Objects.requireNonNull(capturedDpopProofsByJtiAlias.get(jtiAlias), "Missing captured DPoP proof");
        String token = Objects.requireNonNull(tokensByJtiAlias.get(jtiAlias), "Missing captured token");
        executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, dpopProof);
    }

    @When("customer {string} revokes AIS consent {string} for reason {string}")
    public void customerRevokesAisConsent(String customerId, String alias, String reason) {
        ConsentRecord rec = requireConsent(alias);
        ObjectNode body = MAPPER.createObjectNode();
        body.put("reason", reason);
        body.put("psuId", customerId);
        HttpResponse<String> resp = sendBootWithValidDpop(
            "PATCH",
            "/consents/" + rec.consentId() + "/revoke",
            null,
            null,
            body.toString()
        );
        assertEquals(200, resp.statusCode(), resp.body());
        state.consents().put(
            alias,
            new ConsentRecord(alias, rec.consentId(), customerId, rec.permissions(), "Revoked", false)
        );
    }

    @When("the TPP agent reads the transactions of account {string} under AIS consent {string} with valid DPoP")
    public void tppReadsTransactionsUnderAisConsentWithValidDpop(String accountId, String alias) {
        ConsentRecord rec = requireConsent(alias);
        sendBootWithValidDpop("GET", "/accounts/" + accountId + "/transactions", rec.consentId(), null, null);
    }

    @When("the TPP agent reads the accounts under AIS consent {string} with a DPoP proof signed by an unbound key")
    public void tppReadsAccountsWithUnboundDpopKey(String alias) {
        ConsentRecord rec = requireConsent(alias);
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String htu = state.bootBaseUrl() + "/accounts";
        String badProof = signCustomDpopProof(null, token, "GET", htu, state.scopedKey("unbound"), true);
        executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, badProof);
    }

    @When("the TPP agent reads the accounts under AIS consent {string} with a DPoP proof whose {string} claim mismatches")
    public void tppReadsAccountsWithMismatchedClaim(String alias, String claim) {
        ConsentRecord rec = requireConsent(alias);
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String realHtu = state.bootBaseUrl() + "/accounts";
        String htm = "htm".equals(claim) ? "POST" : "GET";
        String htu = "htu".equals(claim) ? state.bootBaseUrl() + "/consents" : realHtu;
        String dpopProof = signCustomDpopProof(null, token, htm, htu, state.scopedKey("mismatch-" + claim), false);
        executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, dpopProof);
    }

    @When("the TPP agent reads the accounts under AIS consent {string} with a DPoP proof whose {string} mismatches the access token")
    public void tppReadsAccountsWithMismatchedAth(String alias, String ignoredClaim) {
        ConsentRecord rec = requireConsent(alias);
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String htu = state.bootBaseUrl() + "/accounts";
        String wrongAthProof = VrpConsentBuilder.issueDpopProof("GET", htu, token + "-tampered");
        executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, wrongAthProof);
    }

    @When("the TPP agent reads the accounts under AIS consent {string} with {string}")
    public void tppReadsAccountsWithAuthMode(String alias, String authMode) {
        ConsentRecord rec = requireConsent(alias);
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String htu = state.bootBaseUrl() + "/accounts";
        if ("missing DPoP proof header".equals(authMode)) {
            executeDpopRequest("GET", "/accounts", rec.consentId(), "DPoP " + token, null);
        } else if ("non-DPoP Bearer authorization scheme".equals(authMode)) {
            String proof = VrpConsentBuilder.issueDpopProof("GET", htu, token);
            executeDpopRequest("GET", "/accounts", rec.consentId(), "Bearer " + token, proof);
        } else {
            throw new IllegalArgumentException("Unsupported authMode: " + authMode);
        }
    }

    @Then("AIS consent {string} has status {string} with a populated {string} timestamp")
    public void aisConsentHasStatusAndPopulatedTimestamp(String alias, String expectedStatus, String fieldName) {
        ConsentRecord rec = requireConsent(alias);
        HttpResponse<String> resp = sendBootWithValidDpop("GET", "/consents/" + rec.consentId(), null, null, null);
        assertEquals(200, resp.statusCode(), resp.body());
        JsonNode data = state.getLastResponseJson().path("Data");
        assertEquals(expectedStatus, data.path("Status").asText(), resp.body());
        String ts = readFieldIgnoreCase(data, fieldName);
        assertFalse(ts.isBlank(), "Expected non-blank timestamp '" + fieldName + "' in " + resp.body());
        Instant.parse(ts);
    }

    @Then("the emitted AIS event {string} for {string} has {string} set to {string}")
    public void emittedAisEventHasFieldSetTo(String topic, String alias, String field, String expectedValue) {
        ConsentRecord rec = requireConsent(alias);
        List<CapturedCloudEvent> matches = state.pollKafkaForMatchingEvent(
            topic,
            Duration.ofSeconds(10),
            event -> rec.consentId().equals(event.mandateId())
                && expectedValue.equals(state.parseJson(event.payloadJson()).path(field).asText())
        );
        assertFalse(
            matches.isEmpty(),
            "Expected CloudEvent on " + topic + " for consent " + rec.consentId() + " with " + field + "=" + expectedValue
        );
        CapturedCloudEvent event = matches.get(matches.size() - 1);
        OpfScenarioState.assertCloudEventsHeaders(event, topic);
    }

    @Then("no cached account data remains in Redis for AIS consent {string}")
    public void noCachedAccountDataRemainsInRedis(String alias) {
        ConsentRecord rec = requireConsent(alias);
        assertNull(
            state.redisGet("ais:accounts:" + rec.consentId()),
            "Stale Redis cache entry remained after revocation for " + rec.consentId()
        );
    }

    @Then("a subsequent account read under AIS consent {string} is forbidden with reason {string}")
    public void subsequentAccountReadIsForbiddenWithReason(String alias, String expectedReason) {
        ConsentRecord rec = requireConsent(alias);
        HttpResponse<String> resp = sendBootWithValidDpop("GET", "/accounts", rec.consentId(), null, null);
        assertEquals(403, resp.statusCode(), resp.body());
        String contentType = resp.headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.contains("problem+json"), "Expected problem+json Content-Type, got: " + contentType);
        JsonNode json = state.getLastResponseJson();
        assertEquals(expectedReason, json.path("type").asText(), resp.body());
    }

    @Then("the DPoP failure code is {string}")
    public void theDpopFailureCodeIs(String expectedErrorCode) {
        HttpResponse<String> resp = state.getLastResponse();
        assertNotNull(resp, "No HTTP response recorded");
        assertEquals(401, resp.statusCode(), resp.body());
        String wwwAuth = resp.headers().firstValue("WWW-Authenticate").orElse("");
        assertTrue(wwwAuth.startsWith("DPoP "), "Expected WWW-Authenticate: DPoP ..., got: " + wwwAuth);
        JsonNode json = state.getLastResponseJson();
        assertEquals(expectedErrorCode, json.path("code").asText(), resp.body());
    }

    private void createAisConsent(String alias, List<String> permissions, Instant expiresAt, String status) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("PsuId", state.getCustomerId());
        ArrayNode permsArray = data.putArray("Permissions");
        permissions.forEach(permsArray::add);
        data.put("ExpirationDateTime", expiresAt.toString());

        HttpResponse<String> resp = sendBootWithValidDpop(
            "POST",
            "/consents",
            null,
            state.scopedKey("ais-create-" + alias),
            root.toString()
        );
        assertEquals(201, resp.statusCode(), resp.body());
        JsonNode dataNode = state.getLastResponseJson().path("Data");
        String consentId = dataNode.path("ConsentId").asText();
        assertFalse(consentId.isBlank(), "Missing ConsentId in response: " + resp.body());
        state.consents().put(
            alias,
            new ConsentRecord(alias, consentId, state.getCustomerId(), permissions, status, false)
        );
    }

    private void authoriseAisConsent(String alias, String customerId) {
        ConsentRecord rec = requireConsent(alias);
        ObjectNode body = MAPPER.createObjectNode();
        body.put("psuId", customerId);
        body.put("scaAuthReference", "SCA-" + state.scopedKey(alias));
        HttpResponse<String> resp = sendBootWithValidDpop(
            "POST",
            "/consents/" + rec.consentId() + "/authorise",
            null,
            null,
            body.toString()
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("Authorised", state.getLastResponseJson().path("Data").path("Status").asText(), resp.body());
        state.consents().put(
            alias,
            new ConsentRecord(alias, rec.consentId(), customerId, rec.permissions(), "Authorised", false)
        );
    }

    private HttpResponse<String> sendBootWithValidDpop(
        String method,
        String path,
        String consentIdHeader,
        String idempotencyKey,
        String body
    ) {
        String fullUrl = state.bootBaseUrl() + path;
        String htu = fullUrl.contains("?") ? fullUrl.substring(0, fullUrl.indexOf('?')) : fullUrl;
        String token = state.issueJwtWithScopes(AIS_SCOPES);
        String dpop = VrpConsentBuilder.issueDpopProof(method, htu, token);
        String interactionId = state.nextTraceparent();

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .header("Authorization", "DPoP " + token)
            .header("DPoP", dpop)
            .header("X-FAPI-Interaction-ID", interactionId)
            .header("x-fapi-financial-id", state.getTppClientId());
        if (consentIdHeader != null && !consentIdHeader.isBlank()) {
            builder.header("X-Consent-ID", consentIdHeader);
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            builder.header("x-idempotency-key", idempotencyKey);
        }
        String upper = method.toUpperCase(Locale.ROOT);
        if ("POST".equals(upper) || "PUT".equals(upper) || "PATCH".equals(upper)) {
            builder.method(upper, HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        } else {
            builder.method(upper, HttpRequest.BodyPublishers.noBody());
        }
        return state.sendRawHttp(builder.build());
    }

    private HttpResponse<String> executeDpopRequest(
        String method,
        String path,
        String consentIdHeader,
        String authorizationHeader,
        String dpopHeader
    ) {
        String fullUrl = state.bootBaseUrl() + path;
        String interactionId = state.nextTraceparent();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(fullUrl))
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", authorizationHeader)
            .header("X-FAPI-Interaction-ID", interactionId)
            .header("x-fapi-financial-id", state.getTppClientId());
        if (consentIdHeader != null && !consentIdHeader.isBlank()) {
            builder.header("X-Consent-ID", consentIdHeader);
        }
        if (dpopHeader != null) {
            builder.header("DPoP", dpopHeader);
        }
        builder.method(method.toUpperCase(Locale.ROOT), HttpRequest.BodyPublishers.noBody());
        return state.sendRawHttp(builder.build());
    }

    private static String signCustomDpopProof(
        String ignoredBaseProof,
        String accessToken,
        String htm,
        String htu,
        String jti,
        boolean useUnboundKey
    ) {
        if (!useUnboundKey) {
            return VrpConsentBuilder.issueDpopProof(htm, htu, accessToken, jti);
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String ath = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(digest.digest(accessToken.getBytes(StandardCharsets.UTF_8)));
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(jti)
                .claim("htm", htm)
                .claim("htu", htu)
                .claim("ath", ath)
                .issueTime(new Date())
                .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(new JOSEObjectType("dpop+jwt"))
                .jwk(UNBOUND_EC_KEY.toPublicJWK())
                .build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new ECDSASigner(UNBOUND_EC_KEY));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to sign custom DPoP proof", ex);
        }
    }

    private static ECKey generateEphemeralEcKey() {
        try {
            return new ECKeyGenerator(Curve.P_256).generate();
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to generate ephemeral EC key", ex);
        }
    }

    private ConsentRecord requireConsent(String alias) {
        return Objects.requireNonNull(state.consents().get(alias), "Unknown AIS consent alias: " + alias);
    }

    private static List<String> parsePermissions(String csv) {
        return Arrays.stream(csv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    }

    private static String readFieldIgnoreCase(JsonNode node, String fieldName) {
        if (node.has(fieldName)) {
            return node.path(fieldName).asText("");
        }
        var fields = node.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (entry.getKey().equalsIgnoreCase(fieldName)) {
                return entry.getValue().asText("");
            }
        }
        return "";
    }
}
