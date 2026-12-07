import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Lightweight Twelve-Factor local OAuth 2.1 / OIDC (PKCE S256) / RFC 9449 DPoP issuer for Open Finance.
 * Publishes OIDC discovery, JWKS, Authorization Code + PKCE S256 login flow for the Dashboard UI,
 * and client_credentials + DPoP cnf.jkt tokens for TPP agents.
 */
public final class LocalOidcIssuer {

    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64U_DEC = Base64.getUrlDecoder();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String KID = "opf-local-oidc-1";
    private static final long AUTH_CODE_TTL_SECONDS = 60L;

    private final RSAPublicKey publicKey;
    private final PrivateKey privateKey;
    private final String issuerUrl;
    private final String audience;
    private final String clientId;
    private final String clientSecret;
    private final Set<String> publicClientIds;
    private final Set<String> allowedRedirectUris;
    private final Set<String> allowedUsers;
    private final String userPassword;
    private final Set<String> corsAllowedOrigins;
    private final Map<String, AuthCodeEntry> authCodes = new ConcurrentHashMap<>();
    private final Map<String, Long> csrfTokens = new ConcurrentHashMap<>();
    private final Map<String, IdpSession> idpSessions = new ConcurrentHashMap<>();

    private record IdpSession(String psuId, long expiresAtEpochSec) {
    }

    private record AuthCodeEntry(
            String clientId,
            String redirectUri,
            String codeChallenge,
            String scope,
            String psuId,
            long expiresAtEpochSec
    ) {
    }

    private LocalOidcIssuer(
            KeyPair keyPair,
            String issuerUrl,
            String audience,
            String clientId,
            String clientSecret,
            Set<String> publicClientIds,
            Set<String> allowedRedirectUris,
            Set<String> allowedUsers,
            String userPassword,
            Set<String> corsAllowedOrigins
    ) {
        this.publicKey = (RSAPublicKey) keyPair.getPublic();
        this.privateKey = keyPair.getPrivate();
        this.issuerUrl = issuerUrl;
        this.audience = audience;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.publicClientIds = publicClientIds;
        this.allowedRedirectUris = allowedRedirectUris;
        this.allowedUsers = allowedUsers;
        this.userPassword = userPassword;
        this.corsAllowedOrigins = corsAllowedOrigins;
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(envOrDefault("OIDC_PORT", "8090"));
        String issuerUrl = envOrDefault("OIDC_ISSUER_URL", "http://oidc-issuer:" + port);
        String audience = envOrDefault("OIDC_AUDIENCE", "open-finance-vrp");
        String clientId = envOrDefault("OIDC_CLIENT_ID", "tpp-local-client");
        String clientSecret = System.getenv("OIDC_CLIENT_SECRET");
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("OIDC_CLIENT_SECRET env variable must be configured");
        }
        Set<String> publicClientIds = splitCsv(envOrDefault("OIDC_PUBLIC_CLIENT_IDS", "opf-dashboard-ui"));
        Set<String> allowedRedirects = splitCsv(envOrDefault(
                "OIDC_ALLOWED_REDIRECT_URIS",
                "http://localhost:18402/callback,http://127.0.0.1:18402/callback"
        ));
        Set<String> allowedUsers = splitCsv(envOrDefault("OIDC_ALLOWED_USERS", "cust-001,cust-002"));
        String userPassword = envOrDefault("OIDC_USER_PASSWORD", envOrDefault("OPF_UI_TEST_USER_PASSWORD", clientSecret));
        Set<String> corsOrigins = splitCsv(envOrDefault(
                "OIDC_CORS_ALLOWED_ORIGINS",
                "http://localhost:18402,http://127.0.0.1:18402"
        ));

        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        LocalOidcIssuer issuer = new LocalOidcIssuer(
                gen.generateKeyPair(),
                issuerUrl,
                audience,
                clientId,
                clientSecret,
                publicClientIds,
                allowedRedirects,
                allowedUsers,
                userPassword,
                corsOrigins
        );

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health", issuer::handleHealth);
        server.createContext("/.well-known/openid-configuration", issuer::handleDiscovery);
        server.createContext("/.well-known/jwks.json", issuer::handleJwks);
        server.createContext("/oauth2/authorize", issuer::handleAuthorize);
        server.createContext("/oauth2/token", issuer::handleToken);
        server.start();
        System.out.println("{\"ts\":\"" + Instant.now() + "\",\"level\":\"INFO\",\"msg\":\"LocalOidcIssuer listening on :" + port + "\"}");
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        sendJson(ex, 200, "{\"status\":\"UP\"}");
    }

    private void handleDiscovery(HttpExchange ex) throws IOException {
        applyCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String publicBase = resolveRequestIssuer(ex);
        String json = "{"
                + "\"issuer\":\"" + escapeJson(issuerUrl) + "\","
                + "\"authorization_endpoint\":\"" + escapeJson(publicBase) + "/oauth2/authorize\","
                + "\"token_endpoint\":\"" + escapeJson(publicBase) + "/oauth2/token\","
                + "\"jwks_uri\":\"" + escapeJson(publicBase) + "/.well-known/jwks.json\","
                + "\"grant_types_supported\":[\"client_credentials\",\"authorization_code\"],"
                + "\"response_types_supported\":[\"code\"],"
                + "\"code_challenge_methods_supported\":[\"S256\"],"
                + "\"token_endpoint_auth_methods_supported\":[\"client_secret_post\",\"client_secret_basic\",\"none\"],"
                + "\"id_token_signing_alg_values_supported\":[\"RS256\"],"
                + "\"dpop_signing_alg_values_supported\":[\"ES256\"]"
                + "}";
        sendJson(ex, 200, json);
    }

    private void handleJwks(HttpExchange ex) throws IOException {
        applyCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String n = B64U.encodeToString(unsignedBytes(publicKey.getModulus()));
        String e = B64U.encodeToString(unsignedBytes(publicKey.getPublicExponent()));
        String json = "{\"keys\":[{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\"" + KID
                + "\",\"n\":\"" + n + "\",\"e\":\"" + e + "\"}]}";
        sendJson(ex, 200, json);
    }

    private void handleAuthorize(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
            Map<String, String> query = parseParams(ex.getRequestURI().getRawQuery(), null);
            String validationErr = validateAuthorizeParams(query);
            if (validationErr != null) {
                sendHtml(ex, 400, "<h1>Invalid OIDC Request</h1><p>" + escapeHtml(validationErr) + "</p>");
                return;
            }
            String existingUser = resolveSessionUser(ex.getRequestHeaders().getFirst("Cookie"));
            if (existingUser != null) {
                issueAuthCodeRedirect(ex, query, existingUser);
                return;
            }
            String csrf = randomToken(24);
            csrfTokens.put(csrf, Instant.now().getEpochSecond() + 300);
            sendHtml(ex, 200, renderLoginHtml(query, csrf, null));
            return;
        }
        if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> params = parseParams(body, ex.getRequestHeaders().getFirst("Content-Type"));
            String csrf = params.getOrDefault("csrf", "");
            Long csrfExp = csrfTokens.remove(csrf);
            if (csrfExp == null || csrfExp < Instant.now().getEpochSecond()) {
                sendHtml(ex, 403, "<h1>Forbidden</h1><p>Expired or invalid CSRF token</p>");
                return;
            }
            String validationErr = validateAuthorizeParams(params);
            if (validationErr != null) {
                sendHtml(ex, 400, "<h1>Invalid OIDC Request</h1><p>" + escapeHtml(validationErr) + "</p>");
                return;
            }
            String username = params.getOrDefault("username", "").trim();
            String password = params.getOrDefault("password", "");
            if (!allowedUsers.contains(username) || !constantTimeEquals(userPassword, password)) {
                String nextCsrf = randomToken(24);
                csrfTokens.put(nextCsrf, Instant.now().getEpochSecond() + 300);
                sendHtml(ex, 401, renderLoginHtml(params, nextCsrf, "Invalid username or password"));
                return;
            }

            String sessionId = randomToken(24);
            idpSessions.put(sessionId, new IdpSession(username, Instant.now().getEpochSecond() + 600));
            ex.getResponseHeaders().set("Set-Cookie", "OPF_IDP_SESSION=" + sessionId + "; HttpOnly; SameSite=Lax; Path=/oauth2");
            issueAuthCodeRedirect(ex, params, username);
            return;
        }
        sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
    }

    private void issueAuthCodeRedirect(HttpExchange ex, Map<String, String> params, String username) throws IOException {
        String code = randomToken(24);
        String scope = params.getOrDefault("scope", "openid profile dashboard:read dashboard:write consents:read payments:execute");
        if (scope.isBlank()) {
            scope = "openid profile dashboard:read dashboard:write consents:read payments:execute";
        }
        authCodes.put(code, new AuthCodeEntry(
                params.get("client_id"),
                params.get("redirect_uri"),
                params.get("code_challenge"),
                scope,
                username,
                Instant.now().getEpochSecond() + AUTH_CODE_TTL_SECONDS
        ));
        String redirect = params.get("redirect_uri")
                + "?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                + "&state=" + URLEncoder.encode(params.get("state"), StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Location", redirect);
        ex.sendResponseHeaders(302, -1);
    }

    private String resolveSessionUser(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("OPF_IDP_SESSION=")) {
                String token = trimmed.substring("OPF_IDP_SESSION=".length()).trim();
                IdpSession sess = idpSessions.get(token);
                if (sess != null && sess.expiresAtEpochSec() >= Instant.now().getEpochSecond()) {
                    return sess.psuId();
                }
            }
        }
        return null;
    }

    private void handleToken(HttpExchange ex) throws IOException {
        applyCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> params = parseParams(body, ex.getRequestHeaders().getFirst("Content-Type"));
        applyBasicAuth(ex.getRequestHeaders().getFirst("Authorization"), params);

        String grantType = params.getOrDefault("grant_type", "");
        if ("authorization_code".equals(grantType)) {
            handleAuthorizationCodeGrant(ex, params);
            return;
        }
        if (!"client_credentials".equals(grantType)) {
            sendJson(ex, 400, "{\"error\":\"unsupported_grant_type\"}");
            return;
        }

        String reqClient = params.getOrDefault("client_id", "");
        String reqSecret = params.getOrDefault("client_secret", "");
        if (!constantTimeEquals(clientId, reqClient) || !constantTimeEquals(clientSecret, reqSecret)) {
            ex.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"open-finance\"");
            sendJson(ex, 401, "{\"error\":\"invalid_client\"}");
            return;
        }

        String defaultScope = envOrDefault(
                "OIDC_DEFAULT_SCOPES",
                "payments:consents:write payments:execute payments:read consents:write consents:read accounts:read"
        );
        String scope = params.get("scope");
        if (scope == null || scope.isBlank()) {
            scope = defaultScope;
        }

        String dpopHeader = ex.getRequestHeaders().getFirst("DPoP");
        String jkt = null;
        if (dpopHeader != null && !dpopHeader.isBlank()) {
            try {
                jkt = verifyDpopAndComputeThumbprint(dpopHeader.trim());
            } catch (Exception badDpop) {
                sendJson(ex, 400, "{\"error\":\"invalid_dpop_proof\",\"error_description\":\""
                        + escapeJson(badDpop.getMessage()) + "\"}");
                return;
            }
        }

        try {
            long ttl = 600L;
            String jwt = signJwt(reqClient, scope, jkt, ttl, true);
            String tokenType = jkt != null ? "DPoP" : "Bearer";
            String resp = "{"
                    + "\"access_token\":\"" + jwt + "\","
                    + "\"token_type\":\"" + tokenType + "\","
                    + "\"expires_in\":" + ttl + ","
                    + "\"scope\":\"" + escapeJson(scope) + "\""
                    + "}";
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            sendJson(ex, 200, resp);
        } catch (Exception err) {
            sendJson(ex, 500, "{\"error\":\"server_error\"}");
        }
    }

    private void handleAuthorizationCodeGrant(HttpExchange ex, Map<String, String> params) throws IOException {
        String code = params.getOrDefault("code", "");
        String reqClientId = params.getOrDefault("client_id", "");
        String redirectUri = params.getOrDefault("redirect_uri", "");
        String codeVerifier = params.getOrDefault("code_verifier", "");

        if (!publicClientIds.contains(reqClientId)) {
            sendJson(ex, 401, "{\"error\":\"invalid_client\"}");
            return;
        }
        AuthCodeEntry entry = authCodes.remove(code);
        if (entry == null || entry.expiresAtEpochSec() < Instant.now().getEpochSecond()) {
            sendJson(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"Authorization code expired or unknown\"}");
            return;
        }
        if (!entry.clientId().equals(reqClientId) || !entry.redirectUri().equals(redirectUri)) {
            sendJson(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"client_id or redirect_uri mismatch\"}");
            return;
        }
        if (codeVerifier.length() < 43) {
            sendJson(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"PKCE code_verifier invalid\"}");
            return;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            String computedChallenge = B64U.encodeToString(hash);
            if (!constantTimeEquals(entry.codeChallenge(), computedChallenge)) {
                sendJson(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"PKCE S256 verification failed\"}");
                return;
            }
            long ttl = 600L;
            String scope = entry.scope().contains("dashboard:")
                    ? entry.scope()
                    : entry.scope() + " dashboard:read dashboard:write consents:read payments:execute";
            String jwt = signJwt(entry.psuId(), scope.trim(), null, ttl, false);
            String resp = "{"
                    + "\"access_token\":\"" + jwt + "\","
                    + "\"token_type\":\"Bearer\","
                    + "\"expires_in\":" + ttl + ","
                    + "\"scope\":\"" + escapeJson(scope.trim()) + "\","
                    + "\"sub\":\"" + escapeJson(entry.psuId()) + "\""
                    + "}";
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            sendJson(ex, 200, resp);
        } catch (Exception err) {
            sendJson(ex, 500, "{\"error\":\"server_error\"}");
        }
    }

    private String validateAuthorizeParams(Map<String, String> params) {
        String reqClient = params.getOrDefault("client_id", "");
        String redirectUri = params.getOrDefault("redirect_uri", "");
        String responseType = params.getOrDefault("response_type", "");
        String method = params.getOrDefault("code_challenge_method", "");
        String challenge = params.getOrDefault("code_challenge", "");
        String state = params.getOrDefault("state", "");
        if (!publicClientIds.contains(reqClient)) {
            return "Unknown public client_id";
        }
        if (!allowedRedirectUris.contains(redirectUri)) {
            return "Unregistered redirect_uri";
        }
        if (!"code".equals(responseType)) {
            return "response_type must be code";
        }
        if (!"S256".equals(method)) {
            return "PKCE code_challenge_method must be S256";
        }
        if (challenge.length() < 43) {
            return "Missing valid PKCE code_challenge";
        }
        if (state.isBlank()) {
            return "Missing OIDC state parameter";
        }
        return null;
    }

    private String renderLoginHtml(Map<String, String> params, String csrf, String errorMessage) {
        String errBlock = errorMessage == null
                ? ""
                : "<div role=\"alert\" style=\"color:#b91c1c;background:#fee2e2;padding:10px;border-radius:6px;margin-bottom:12px\">"
                        + escapeHtml(errorMessage) + "</div>";
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1" />
                  <title>OPF Customer OIDC Sign-In</title>
                  <style>
                    body { font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 24px; display: grid; place-items: center; min-height: 100vh; }
                    main { background: #1e293b; padding: 24px; border-radius: 12px; width: 100%%; max-width: 380px; box-sizing: border-box; }
                    label { display: block; margin-top: 12px; font-weight: 600; }
                    input { width: 100%%; box-sizing: border-box; padding: 10px; margin-top: 6px; border-radius: 6px; border: 1px solid #475569; background: #0f172a; color: #f8fafc; }
                    button { width: 100%%; margin-top: 18px; padding: 12px; border: 0; border-radius: 6px; background: #0284c7; color: #ffffff; font-weight: 700; cursor: pointer; }
                  </style>
                </head>
                <body>
                  <main>
                    <h1>Open Finance Sign-In</h1>
                    <p>Sign in with your customer ID to authorise Open Finance Dashboard access.</p>
                    %s
                    <form method="post" action="/oauth2/authorize">
                      <input type="hidden" name="csrf" value="%s" />
                      <input type="hidden" name="client_id" value="%s" />
                      <input type="hidden" name="redirect_uri" value="%s" />
                      <input type="hidden" name="response_type" value="%s" />
                      <input type="hidden" name="code_challenge_method" value="%s" />
                      <input type="hidden" name="code_challenge" value="%s" />
                      <input type="hidden" name="state" value="%s" />
                      <input type="hidden" name="scope" value="%s" />
                      <label for="username">Username</label>
                      <input id="username" name="username" type="text" autocomplete="username" required />
                      <label for="password">Password</label>
                      <input id="password" name="password" type="password" autocomplete="current-password" required />
                      <button type="submit">Sign in</button>
                    </form>
                  </main>
                </body>
                </html>
                """.formatted(
                errBlock,
                escapeHtml(csrf),
                escapeHtml(params.getOrDefault("client_id", "")),
                escapeHtml(params.getOrDefault("redirect_uri", "")),
                escapeHtml(params.getOrDefault("response_type", "")),
                escapeHtml(params.getOrDefault("code_challenge_method", "")),
                escapeHtml(params.getOrDefault("code_challenge", "")),
                escapeHtml(params.getOrDefault("state", "")),
                escapeHtml(params.getOrDefault("scope", "openid profile dashboard:read dashboard:write"))
        );
    }

    private String signJwt(String subject, String scope, String jkt, long ttlSeconds, boolean includeTppClaim) throws Exception {
        long now = Instant.now().getEpochSecond();
        String headerJson = "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"" + KID + "\"}";
        StringBuilder claims = new StringBuilder();
        claims.append("{");
        claims.append("\"iss\":\"").append(escapeJson(issuerUrl)).append("\",");
        claims.append("\"sub\":\"").append(escapeJson(subject)).append("\",");
        if (includeTppClaim) {
            claims.append("\"client_id\":\"").append(escapeJson(subject)).append("\",");
            claims.append("\"tpp_id\":\"").append(escapeJson(subject)).append("\",");
        }
        claims.append("\"aud\":\"").append(escapeJson(audience)).append("\",");
        claims.append("\"scope\":\"").append(escapeJson(scope)).append("\",");
        claims.append("\"jti\":\"").append(UUID.randomUUID()).append("\",");
        claims.append("\"iat\":").append(now).append(",");
        claims.append("\"nbf\":").append(now - 5).append(",");
        claims.append("\"exp\":").append(now + ttlSeconds);
        if (jkt != null) {
            claims.append(",\"cnf\":{\"jkt\":\"").append(escapeJson(jkt)).append("\"}");
        }
        claims.append("}");

        String signingInput = B64U.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "." + B64U.encodeToString(claims.toString().getBytes(StandardCharsets.UTF_8));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(privateKey);
        sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + B64U.encodeToString(sig.sign());
    }

    private void applyCorsHeaders(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && corsAllowedOrigins.contains(origin)) {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
            ex.getResponseHeaders().set("Vary", "Origin");
            ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        }
    }

    private String resolveRequestIssuer(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host != null && !host.isBlank()) {
            return "http://" + host.trim();
        }
        return issuerUrl;
    }

    private static String verifyDpopAndComputeThumbprint(String dpopJwt) throws Exception {
        String[] parts = dpopJwt.split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Malformed DPoP JWT");
        }
        String headerJson = new String(B64U_DEC.decode(parts[0]), StandardCharsets.UTF_8);
        String typ = extractJsonString(headerJson, "typ");
        String alg = extractJsonString(headerJson, "alg");
        if (!"dpop+jwt".equalsIgnoreCase(typ) || !"ES256".equals(alg)) {
            throw new IllegalArgumentException("DPoP header must use typ=dpop+jwt and alg=ES256");
        }
        String kty = extractJsonString(headerJson, "kty");
        String crv = extractJsonString(headerJson, "crv");
        String x = extractJsonString(headerJson, "x");
        String y = extractJsonString(headerJson, "y");
        if (!"EC".equals(kty) || !"P-256".equals(crv) || x == null || y == null) {
            throw new IllegalArgumentException("DPoP jwk must be EC P-256");
        }

        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec ecSpec = params.getParameterSpec(ECParameterSpec.class);
        ECPoint point = new ECPoint(new BigInteger(1, B64U_DEC.decode(x)), new BigInteger(1, B64U_DEC.decode(y)));
        ECPublicKey ecPub = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, ecSpec));

        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(ecPub);
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        if (!verifier.verify(B64U_DEC.decode(parts[2]))) {
            throw new IllegalArgumentException("Invalid DPoP signature");
        }

        String canonicalJwk = "{\"crv\":\"" + crv + "\",\"kty\":\"EC\",\"x\":\"" + x + "\",\"y\":\"" + y + "\"}";
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonicalJwk.getBytes(StandardCharsets.UTF_8));
        return B64U.encodeToString(digest);
    }

    private static String extractJsonString(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static Map<String, String> parseParams(String body, String contentType) {
        Map<String, String> result = new HashMap<>();
        if (body == null || body.isBlank()) {
            return result;
        }
        if (contentType != null && contentType.contains("application/json")) {
            Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
            while (m.find()) {
                result.put(m.group(1), m.group(2));
            }
            return result;
        }
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                result.put(k, v);
            }
        }
        return result;
    }

    private static void applyBasicAuth(String authHeader, Map<String, String> params) {
        if (authHeader == null || !authHeader.startsWith("Basic ")) {
            return;
        }
        String decoded = new String(Base64.getDecoder().decode(authHeader.substring(6).trim()), StandardCharsets.UTF_8);
        int colon = decoded.indexOf(':');
        if (colon > 0) {
            params.putIfAbsent("client_id", decoded.substring(0, colon));
            params.putIfAbsent("client_secret", decoded.substring(colon + 1));
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            byte[] trimmed = new byte[raw.length - 1];
            System.arraycopy(raw, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return raw;
    }

    private static Set<String> splitCsv(String csv) {
        return Arrays.stream((csv == null ? "" : csv).split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
    }

    private static String randomToken(int byteCount) {
        byte[] bytes = new byte[byteCount];
        SECURE_RANDOM.nextBytes(bytes);
        return B64U.encodeToString(bytes);
    }

    private static String envOrDefault(String name, String fallback) {
        String val = System.getenv(name);
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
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
