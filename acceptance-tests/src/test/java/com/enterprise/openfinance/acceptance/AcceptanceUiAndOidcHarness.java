package com.enterprise.openfinance.acceptance;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Acceptance harness hosting real OIDC Authorization Code + PKCE (S256) and the built
 * OPF_Agentive_Platform_V4/frontend-x-bank-souq SPA when external UI/OIDC env vars are unset.
 */
final class AcceptanceUiAndOidcHarness {

    private static final String ACCEPTANCE_ISSUER = "https://opf-acceptance.local";
    private static final String ACCEPTANCE_AUDIENCE = "open-finance-vrp";
    private static final String PUBLIC_CLIENT_ID = "opf-dashboard-ui";
    private static final Set<String> ALLOWED_USERS = Set.of("cust-001", "cust-002");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();

    private static final OpfAcceptanceApplication.RuntimeRsaKeyring SHARED_KEYRING = generateSharedKeyring();
    private static final String EPHEMERAL_TEST_PASSWORD = randomToken(18);
    private static final AtomicInteger API_PORT = new AtomicInteger(0);
    private static final Map<String, AuthCodeEntry> AUTH_CODES = new ConcurrentHashMap<>();
    private static final Map<String, Long> CSRF_TOKENS = new ConcurrentHashMap<>();
    private static final Map<String, IdpSession> IDP_SESSIONS = new ConcurrentHashMap<>();

    private record IdpSession(String psuId, long expiresAtEpochSec) {}

    private static volatile boolean started = false;
    private static volatile String resolvedOidcBaseUrl = "";
    private static volatile String resolvedUiBaseUrl = "";
    private static volatile Path uiDistDir;

    private record AuthCodeEntry(
        String clientId,
        String redirectUri,
        String codeChallenge,
        String scope,
        String psuId,
        long expiresAtEpochSec
    ) {}

    private AcceptanceUiAndOidcHarness() {}

    static OpfAcceptanceApplication.RuntimeRsaKeyring sharedKeyring() {
        return SHARED_KEYRING;
    }

    static void setApiPort(int port) {
        API_PORT.set(port);
    }

    static synchronized void ensureStartedAndRegisterProperties(DynamicPropertyRegistry registry) {
        if (!started) {
            try {
                startInternalServers();
                started = true;
            } catch (Exception ex) {
                throw new IllegalStateException("Failed starting acceptance OIDC PKCE / Dashboard UI harness", ex);
            }
        }
        String uiOrigin = resolvedUiBaseUrl;
        registry.add("openfinance.security.cors-allowed-origins", () -> uiOrigin);
    }

    private static void startInternalServers() throws Exception {
        String envOidc = System.getenv("OPF_OIDC_ISSUER_URL");
        String envUi = System.getenv("OPF_UI_BASE_URL");
        if (envOidc != null && !envOidc.isBlank() && envUi != null && !envUi.isBlank()) {
            resolvedOidcBaseUrl = envOidc.trim();
            resolvedUiBaseUrl = envUi.trim();
            return;
        }

        uiDistDir = locateUiDist();

        HttpServer uiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        uiServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        int uiPort = uiServer.getAddress().getPort();
        resolvedUiBaseUrl = "http://127.0.0.1:" + uiPort;

        HttpServer oidcServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        oidcServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        int oidcPort = oidcServer.getAddress().getPort();
        resolvedOidcBaseUrl = "http://127.0.0.1:" + oidcPort;

        uiServer.createContext("/", AcceptanceUiAndOidcHarness::handleUiRequest);
        uiServer.start();

        oidcServer.createContext("/.well-known/openid-configuration", AcceptanceUiAndOidcHarness::handleDiscovery);
        oidcServer.createContext("/.well-known/jwks.json", AcceptanceUiAndOidcHarness::handleJwks);
        oidcServer.createContext("/oauth2/authorize", AcceptanceUiAndOidcHarness::handleAuthorize);
        oidcServer.createContext("/oauth2/token", AcceptanceUiAndOidcHarness::handleToken);
        oidcServer.start();

        System.setProperty("opf.ui.baseUrl", resolvedUiBaseUrl);
        System.setProperty("opf.oidc.issuerUrl", resolvedOidcBaseUrl);
        System.setProperty("opf.ui.testUserPassword", EPHEMERAL_TEST_PASSWORD);
    }

    private static void handleUiRequest(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if ("/config.js".equals(path)) {
            int port = API_PORT.get();
            String apiUrl = port > 0 ? "http://127.0.0.1:" + port : "";
            String js = "window.__OPF_CONFIG__ = {"
                + "apiBaseUrl: \"" + escapeJson(apiUrl) + "\","
                + "oidcIssuerUrl: \"" + escapeJson(resolvedOidcBaseUrl) + "\","
                + "oidcClientId: \"" + PUBLIC_CLIENT_ID + "\","
                + "oidcScopes: \"openid profile dashboard:read dashboard:write consents:read payments:execute\""
                + "};";
            byte[] bytes = js.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/javascript; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
            return;
        }

        if (uiDistDir == null || !Files.isDirectory(uiDistDir)) {
            byte[] err = "Compiled UI dist directory not found; cannot serve OF-J4-DASH-UI".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(503, err.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(err);
            }
            return;
        }

        String rel = path == null || "/".equals(path) ? "index.html" : path.replaceFirst("^/+", "");
        Path candidate = uiDistDir.resolve(rel).normalize();
        if (!candidate.startsWith(uiDistDir) || !Files.isRegularFile(candidate)) {
            candidate = uiDistDir.resolve("index.html");
        }
        String ct = contentTypeFor(candidate.getFileName().toString());
        byte[] bytes = Files.readAllBytes(candidate);
        ex.getResponseHeaders().set("Content-Type", ct);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void handleDiscovery(HttpExchange ex) throws IOException {
        applyCors(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        String json = "{"
            + "\"issuer\":\"" + ACCEPTANCE_ISSUER + "\","
            + "\"authorization_endpoint\":\"" + resolvedOidcBaseUrl + "/oauth2/authorize\","
            + "\"token_endpoint\":\"" + resolvedOidcBaseUrl + "/oauth2/token\","
            + "\"jwks_uri\":\"" + resolvedOidcBaseUrl + "/.well-known/jwks.json\","
            + "\"grant_types_supported\":[\"client_credentials\",\"authorization_code\"],"
            + "\"response_types_supported\":[\"code\"],"
            + "\"code_challenge_methods_supported\":[\"S256\"],"
            + "\"token_endpoint_auth_methods_supported\":[\"client_secret_post\",\"client_secret_basic\",\"none\"]"
            + "}";
        sendJson(ex, 200, json);
    }

    private static void handleJwks(HttpExchange ex) throws IOException {
        applyCors(ex);
        RSAPublicKey pub = SHARED_KEYRING.publicKey();
        String n = B64U.encodeToString(unsignedBytes(pub.getModulus()));
        String e = B64U.encodeToString(unsignedBytes(pub.getPublicExponent()));
        sendJson(ex, 200, "{\"keys\":[{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\"opf-acc-rsa-1\",\"n\":\""
            + n + "\",\"e\":\"" + e + "\"}]}");
    }

    private static void handleAuthorize(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        String expectedRedirect = resolvedUiBaseUrl + "/callback";
        if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
            Map<String, String> q = parseParams(ex.getRequestURI().getRawQuery());
            if (!PUBLIC_CLIENT_ID.equals(q.get("client_id"))
                || !expectedRedirect.equals(q.get("redirect_uri"))
                || !"code".equals(q.get("response_type"))
                || !"S256".equals(q.get("code_challenge_method"))
                || q.getOrDefault("code_challenge", "").length() < 43
                || q.getOrDefault("state", "").isBlank()) {
                sendHtml(ex, 400, "<h1>Invalid OIDC PKCE Request</h1>");
                return;
            }
            String existingUser = resolveSessionUser(ex.getRequestHeaders().getFirst("Cookie"));
            if (existingUser != null) {
                String code = randomToken(18);
                AUTH_CODES.put(code, new AuthCodeEntry(
                    q.get("client_id"),
                    q.get("redirect_uri"),
                    q.get("code_challenge"),
                    q.getOrDefault("scope", "openid profile dashboard:read dashboard:write consents:read payments:execute"),
                    existingUser,
                    Instant.now().getEpochSecond() + 60
                ));
                String target = expectedRedirect
                    + "?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                    + "&state=" + URLEncoder.encode(q.get("state"), StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Location", target);
                ex.sendResponseHeaders(302, -1);
                return;
            }
            String csrf = randomToken(16);
            CSRF_TOKENS.put(csrf, Instant.now().getEpochSecond() + 300);
            sendHtml(ex, 200, renderForm(q, csrf));
            return;
        }
        if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> p = parseParams(body);
            Long exp = CSRF_TOKENS.remove(p.getOrDefault("csrf", ""));
            String user = p.getOrDefault("username", "").trim();
            String pass = p.getOrDefault("password", "");
            if (exp == null || exp < Instant.now().getEpochSecond()
                || !ALLOWED_USERS.contains(user)
                || !MessageDigest.isEqual(
                    EPHEMERAL_TEST_PASSWORD.getBytes(StandardCharsets.UTF_8),
                    pass.getBytes(StandardCharsets.UTF_8))) {
                sendHtml(ex, 401, "<h1>Unauthorized</h1>");
                return;
            }
            String sessionId = randomToken(24);
            IDP_SESSIONS.put(sessionId, new IdpSession(user, Instant.now().getEpochSecond() + 600));
            ex.getResponseHeaders().set("Set-Cookie", "OPF_IDP_SESSION=" + sessionId + "; HttpOnly; SameSite=Lax; Path=/oauth2");
            String code = randomToken(18);
            AUTH_CODES.put(code, new AuthCodeEntry(
                p.get("client_id"),
                p.get("redirect_uri"),
                p.get("code_challenge"),
                p.getOrDefault("scope", "openid profile dashboard:read dashboard:write consents:read payments:execute"),
                user,
                Instant.now().getEpochSecond() + 60
            ));
            String target = expectedRedirect
                + "?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                + "&state=" + URLEncoder.encode(p.get("state"), StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Location", target);
            ex.sendResponseHeaders(302, -1);
            return;
        }
        sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
    }

    private static void handleToken(HttpExchange ex) throws IOException {
        applyCors(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> p = parseParams(body);
        AuthCodeEntry entry = AUTH_CODES.remove(p.getOrDefault("code", ""));
        if (entry == null
            || entry.expiresAtEpochSec() < Instant.now().getEpochSecond()
            || !"authorization_code".equals(p.get("grant_type"))
            || !entry.clientId().equals(p.get("client_id"))
            || !entry.redirectUri().equals(p.get("redirect_uri"))) {
            sendJson(ex, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        try {
            String verifier = p.getOrDefault("code_verifier", "");
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            String challenge = B64U.encodeToString(sha);
            if (!MessageDigest.isEqual(
                entry.codeChallenge().getBytes(StandardCharsets.US_ASCII),
                challenge.getBytes(StandardCharsets.US_ASCII))) {
                sendJson(ex, 400, "{\"error\":\"invalid_grant\"}");
                return;
            }
            String jwt = signCustomerJwt(entry.psuId(), entry.scope());
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            sendJson(ex, 200, "{"
                + "\"access_token\":\"" + jwt + "\","
                + "\"token_type\":\"Bearer\","
                + "\"expires_in\":600,"
                + "\"scope\":\"" + escapeJson(entry.scope()) + "\","
                + "\"sub\":\"" + escapeJson(entry.psuId()) + "\""
                + "}");
        } catch (Exception exErr) {
            sendJson(ex, 500, "{\"error\":\"server_error\"}");
        }
    }

    private static String signCustomerJwt(String psuId, String scope) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .issuer(ACCEPTANCE_ISSUER)
            .audience(ACCEPTANCE_AUDIENCE)
            .subject(psuId)
            .claim("scope", scope)
            .claim("roles", List.of("ROLE_CUSTOMER"))
            .jwtID(UUID.randomUUID().toString())
            .issueTime(Date.from(now))
            .notBeforeTime(Date.from(now.minusSeconds(5)))
            .expirationTime(Date.from(now.plusSeconds(600)))
            .build();
        SignedJWT jwt = new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("opf-acc-rsa-1").build(),
            claims
        );
        jwt.sign(new RSASSASigner(SHARED_KEYRING.privateKey()));
        return jwt.serialize();
    }

    private static void applyCors(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && origin.equals(resolvedUiBaseUrl)) {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
            ex.getResponseHeaders().set("Vary", "Origin");
            ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        }
    }

    private static Path locateUiDist() {
        String envDist = System.getenv("OPF_UI_DIST_DIR");
        if (envDist != null && !envDist.isBlank()) {
            Path p = Path.of(envDist.trim()).toAbsolutePath().normalize();
            if (Files.isDirectory(p)) return p;
        }
        String propDist = System.getProperty("opf.ui.distDir");
        if (propDist != null && !propDist.isBlank()) {
            Path p = Path.of(propDist.trim()).toAbsolutePath().normalize();
            if (Files.isDirectory(p)) return p;
        }
        List<Path> candidates = List.of(
            Path.of("../opf-v4-dash-ui/frontend-x-bank-souq/dist"),
            Path.of("../../opf-v4-dash-ui/frontend-x-bank-souq/dist"),
            Path.of("../opf-v4/frontend-x-bank-souq/dist"),
            Path.of("../../opf-v4/frontend-x-bank-souq/dist"),
            Path.of("opf-v4/frontend-x-bank-souq/dist"),
            Path.of("acceptance-tests/ui-dist"),
            Path.of("ui-dist")
        );
        for (Path c : candidates) {
            Path norm = c.toAbsolutePath().normalize();
            if (Files.isDirectory(norm) && Files.isRegularFile(norm.resolve("index.html"))) {
                return norm;
            }
        }
        return null;
    }

    private static String renderForm(Map<String, String> q, String csrf) {
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>OIDC Sign-In</title></head><body>
            <main><h1>Open Finance Sign-In</h1><form method="post" action="/oauth2/authorize">
            <input type="hidden" name="csrf" value="%s" />
            <input type="hidden" name="client_id" value="%s" />
            <input type="hidden" name="redirect_uri" value="%s" />
            <input type="hidden" name="code_challenge" value="%s" />
            <input type="hidden" name="state" value="%s" />
            <input type="hidden" name="scope" value="%s" />
            <label for="username">Username</label><input id="username" name="username" type="text" required />
            <label for="password">Password</label><input id="password" name="password" type="password" required />
            <button type="submit">Sign in</button></form></main></body></html>
            """.formatted(
            esc(csrf),
            esc(q.get("client_id")),
            esc(q.get("redirect_uri")),
            esc(q.get("code_challenge")),
            esc(q.get("state")),
            esc(q.getOrDefault("scope", "openid profile dashboard:read dashboard:write consents:read payments:execute"))
        );
    }

    private static String resolveSessionUser(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("OPF_IDP_SESSION=")) {
                String token = trimmed.substring("OPF_IDP_SESSION=".length()).trim();
                IdpSession sess = IDP_SESSIONS.get(token);
                if (sess != null && sess.expiresAtEpochSec() >= Instant.now().getEpochSecond()) {
                    return sess.psuId();
                }
            }
        }
        return null;
    }

    private static Map<String, String> parseParams(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                out.put(
                    URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8)
                );
            }
        }
        return out;
    }

    private static String contentTypeFor(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".js") || name.endsWith(".mjs")) return "application/javascript; charset=utf-8";
        if (name.endsWith(".css")) return "text/css; charset=utf-8";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".json")) return "application/json; charset=utf-8";
        return "application/octet-stream";
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            byte[] out = new byte[raw.length - 1];
            System.arraycopy(raw, 1, out, 0, out.length);
            return out;
        }
        return raw;
    }

    private static OpfAcceptanceApplication.RuntimeRsaKeyring generateSharedKeyring() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair kp = gen.generateKeyPair();
            return new OpfAcceptanceApplication.RuntimeRsaKeyring((RSAPublicKey) kp.getPublic(), (RSAPrivateKey) kp.getPrivate());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed generating acceptance RSA keyring", ex);
        }
    }

    private static String randomToken(int bytesLen) {
        byte[] buf = new byte[bytesLen];
        SECURE_RANDOM.nextBytes(buf);
        return B64U.encodeToString(buf);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String escapeJson(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendHtml(HttpExchange ex, int status, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
