import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight Twelve-Factor local OAuth 2.1 / OIDC / RFC 9449 DPoP issuer for Open Finance.
 * Publishes OIDC discovery, JWKS, and mints RS256 JWTs bound via cnf.jkt when DPoP proof is presented.
 */
public final class LocalOidcIssuer {

    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64U_DEC = Base64.getUrlDecoder();
    private static final String KID = "opf-local-oidc-1";

    private final RSAPublicKey publicKey;
    private final PrivateKey privateKey;
    private final String issuerUrl;
    private final String audience;
    private final String clientId;
    private final String clientSecret;

    private LocalOidcIssuer(
            KeyPair keyPair,
            String issuerUrl,
            String audience,
            String clientId,
            String clientSecret
    ) {
        this.publicKey = (RSAPublicKey) keyPair.getPublic();
        this.privateKey = keyPair.getPrivate();
        this.issuerUrl = issuerUrl;
        this.audience = audience;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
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

        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        LocalOidcIssuer issuer = new LocalOidcIssuer(gen.generateKeyPair(), issuerUrl, audience, clientId, clientSecret);

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health", issuer::handleHealth);
        server.createContext("/.well-known/openid-configuration", issuer::handleDiscovery);
        server.createContext("/.well-known/jwks.json", issuer::handleJwks);
        server.createContext("/oauth2/token", issuer::handleToken);
        server.start();
        System.out.println("{\"ts\":\"" + Instant.now() + "\",\"level\":\"INFO\",\"msg\":\"LocalOidcIssuer listening on :" + port + "\"}");
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        sendJson(ex, 200, "{\"status\":\"UP\"}");
    }

    private void handleDiscovery(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String json = "{"
                + "\"issuer\":\"" + escapeJson(issuerUrl) + "\","
                + "\"token_endpoint\":\"" + escapeJson(issuerUrl) + "/oauth2/token\","
                + "\"jwks_uri\":\"" + escapeJson(issuerUrl) + "/.well-known/jwks.json\","
                + "\"grant_types_supported\":[\"client_credentials\"],"
                + "\"token_endpoint_auth_methods_supported\":[\"client_secret_post\",\"client_secret_basic\"],"
                + "\"id_token_signing_alg_values_supported\":[\"RS256\"],"
                + "\"dpop_signing_alg_values_supported\":[\"ES256\"]"
                + "}";
        sendJson(ex, 200, json);
    }

    private void handleJwks(HttpExchange ex) throws IOException {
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

    private void handleToken(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> params = parseParams(body, ex.getRequestHeaders().getFirst("Content-Type"));
        applyBasicAuth(ex.getRequestHeaders().getFirst("Authorization"), params);

        String grantType = params.getOrDefault("grant_type", "");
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
            String jwt = signJwt(reqClient, scope, jkt, ttl);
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

    private String signJwt(String subject, String scope, String jkt, long ttlSeconds) throws Exception {
        long now = Instant.now().getEpochSecond();
        String headerJson = "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"" + KID + "\"}";
        StringBuilder claims = new StringBuilder();
        claims.append("{");
        claims.append("\"iss\":\"").append(escapeJson(issuerUrl)).append("\",");
        claims.append("\"sub\":\"").append(escapeJson(subject)).append("\",");
        claims.append("\"client_id\":\"").append(escapeJson(subject)).append("\",");
        claims.append("\"tpp_id\":\"").append(escapeJson(subject)).append("\",");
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

    private static String envOrDefault(String name, String fallback) {
        String val = System.getenv(name);
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
