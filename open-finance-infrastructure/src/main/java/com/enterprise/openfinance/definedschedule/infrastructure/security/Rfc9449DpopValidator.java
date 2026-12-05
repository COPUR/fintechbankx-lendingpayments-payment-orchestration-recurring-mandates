package com.enterprise.openfinance.definedschedule.infrastructure.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Rfc9449DpopValidator {

    private static final JOSEObjectType DPOP_TYP = new JOSEObjectType("dpop+jwt");
    private static final Set<JWSAlgorithm> ALLOWED_ALGORITHMS = Set.of(
            JWSAlgorithm.ES256,
            JWSAlgorithm.RS256,
            JWSAlgorithm.PS256
    );
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    private static final Duration JTI_TTL = Duration.ofMinutes(5);
    private static final int MAX_SEEN_JTIS = 10_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, Instant> seenJtis = new ConcurrentHashMap<>();

    public Rfc9449DpopValidator(Clock clock) {
        this.clock = clock;
    }

    public void validate(
            String rawDpopProof,
            String accessTokenValue,
            Jwt verifiedAccessJwt,
            String httpMethod,
            String canonicalRequestUri
    ) {
        if (rawDpopProof == null || rawDpopProof.isBlank()) {
            throw new DpopValidationException("dpop_missing", "DPoP proof header is required.");
        }

        SignedJWT dpopJwt;
        try {
            dpopJwt = SignedJWT.parse(rawDpopProof.trim());
        } catch (ParseException ex) {
            throw new DpopValidationException("dpop_malformed", "Malformed DPoP proof JWT.", ex);
        }

        JWSHeader header = dpopJwt.getHeader();
        if (!DPOP_TYP.equals(header.getType())) {
            throw new DpopValidationException("dpop_invalid_typ", "DPoP proof header typ must be dpop+jwt.");
        }

        JWSAlgorithm alg = header.getAlgorithm();
        if (alg == null || !ALLOWED_ALGORITHMS.contains(alg)) {
            throw new DpopValidationException("dpop_unsupported_alg", "Unsupported DPoP JWS algorithm: " + alg);
        }

        JWK jwk = header.getJWK();
        if (jwk == null || jwk.isPrivate()) {
            throw new DpopValidationException("dpop_invalid_jwk", "DPoP proof must embed a public JWK without private key parameters.");
        }

        verifySignature(dpopJwt, alg, jwk);

        JWTClaimsSet claims;
        try {
            claims = dpopJwt.getJWTClaimsSet();
        } catch (ParseException ex) {
            throw new DpopValidationException("dpop_invalid_claims", "Unable to read DPoP claims.", ex);
        }

        String htm = getRequiredStringClaim(claims, "htm", "dpop_missing_htm");
        if (!htm.equalsIgnoreCase(httpMethod)) {
            throw new DpopValidationException("dpop_htm_mismatch", "DPoP htm claim does not match request HTTP method.");
        }

        String htu = getRequiredStringClaim(claims, "htu", "dpop_missing_htu");
        if (!htu.equals(canonicalRequestUri)) {
            throw new DpopValidationException("dpop_htu_mismatch", "DPoP htu claim does not match canonical request URI.");
        }

        Date issuedAt = claims.getIssueTime();
        Instant now = Instant.now(clock);
        if (issuedAt == null
                || issuedAt.toInstant().isAfter(now.plus(CLOCK_SKEW))
                || issuedAt.toInstant().isBefore(now.minus(JTI_TTL).minus(CLOCK_SKEW))) {
            throw new DpopValidationException("dpop_iat_invalid", "DPoP iat is outside allowed freshness window.");
        }

        String expectedAth = sha256Base64Url(accessTokenValue);
        String actualAth = getRequiredStringClaim(claims, "ath", "dpop_missing_ath");
        if (!MessageDigest.isEqual(expectedAth.getBytes(StandardCharsets.UTF_8), actualAth.getBytes(StandardCharsets.UTF_8))) {
            throw new DpopValidationException("dpop_ath_mismatch", "DPoP ath claim does not match access token hash.");
        }

        String expectedJkt = computeJwkThumbprint(jwk);
        String tokenJkt = extractTokenJkt(verifiedAccessJwt);
        if (!MessageDigest.isEqual(expectedJkt.getBytes(StandardCharsets.UTF_8), tokenJkt.getBytes(StandardCharsets.UTF_8))) {
            throw new DpopValidationException("dpop_cnf_jkt_mismatch", "Access token cnf.jkt does not match DPoP public JWK thumbprint.");
        }

        String jti = getRequiredStringClaim(claims, "jti", "dpop_missing_jti");
        evictExpiredJtis(now);
        if (seenJtis.size() >= MAX_SEEN_JTIS) {
            throw new DpopValidationException("dpop_replay_cache_full", "DPoP replay cache capacity exceeded.");
        }
        if (seenJtis.putIfAbsent(jti, now.plus(JTI_TTL)) != null) {
            throw new DpopValidationException("dpop_replay_detected", "DPoP proof jti replay detected.");
        }
    }

    private static void verifySignature(SignedJWT dpopJwt, JWSAlgorithm alg, JWK jwk) {
        try {
            JWSVerifier verifier;
            if (JWSAlgorithm.ES256.equals(alg) && jwk instanceof ECKey ecKey) {
                verifier = new ECDSAVerifier(ecKey);
            } else if ((JWSAlgorithm.RS256.equals(alg) || JWSAlgorithm.PS256.equals(alg)) && jwk instanceof RSAKey rsaKey) {
                verifier = new RSASSAVerifier(rsaKey);
            } else {
                throw new DpopValidationException("dpop_key_alg_mismatch", "JWK key type does not match JWS algorithm " + alg);
            }

            if (!dpopJwt.verify(verifier)) {
                throw new DpopValidationException("dpop_signature_invalid", "DPoP cryptographic signature verification failed.");
            }
        } catch (JOSEException ex) {
            throw new DpopValidationException("dpop_signature_error", "DPoP signature verification error.", ex);
        }
    }

    private static String computeJwkThumbprint(JWK jwk) {
        try {
            return jwk.computeThumbprint().toString();
        } catch (JOSEException ex) {
            throw new DpopValidationException("dpop_thumbprint_error", "Failed to compute JWK thumbprint.", ex);
        }
    }

    private static String extractTokenJkt(Jwt jwt) {
        Map<String, Object> cnf = jwt.getClaimAsMap("cnf");
        if (cnf == null || !(cnf.get("jkt") instanceof String jkt) || jkt.isBlank()) {
            throw new DpopValidationException("token_cnf_jkt_missing", "Access token is missing sender-constrained cnf.jkt claim.");
        }
        return jkt;
    }

    private static String getRequiredStringClaim(JWTClaimsSet claims, String name, String errorCode) {
        try {
            String value = claims.getStringClaim(name);
            if (value == null || value.isBlank()) {
                throw new DpopValidationException(errorCode, "DPoP claim '" + name + "' is required.");
            }
            return value;
        } catch (ParseException ex) {
            throw new DpopValidationException(errorCode, "Invalid DPoP claim '" + name + "'.", ex);
        }
    }

    private void evictExpiredJtis(Instant now) {
        seenJtis.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
    }

    public static String sha256Base64Url(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
