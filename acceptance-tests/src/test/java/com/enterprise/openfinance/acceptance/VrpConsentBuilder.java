package com.enterprise.openfinance.acceptance;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Deterministic test-data and FAPI 2.0 header builder for VRP consents and collections.
 */
public final class VrpConsentBuilder {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ECKey DPOP_EC_KEY = generateDpopKey();

    private String psuId = "cust-001";
    private String tppId = "TPP-BDSP-01";
    private BigDecimal perPaymentCap = null;
    private BigDecimal monthlyCap = new BigDecimal("1000.00");
    private String currency = "AED";
    private int validDays = 30;

    private VrpConsentBuilder() {}

    public static VrpConsentBuilder aVrpConsent() {
        return new VrpConsentBuilder();
    }

    public VrpConsentBuilder psuId(String psuId) {
        this.psuId = psuId;
        return this;
    }

    public VrpConsentBuilder tppId(String tppId) {
        this.tppId = tppId;
        return this;
    }

    public VrpConsentBuilder perPaymentCap(String amount) {
        this.perPaymentCap = new BigDecimal(amount);
        return this;
    }

    public VrpConsentBuilder monthlyCap(String amount) {
        this.monthlyCap = new BigDecimal(amount);
        return this;
    }

    public VrpConsentBuilder currency(String currency) {
        this.currency = currency;
        return this;
    }

    public BigDecimal getPerPaymentCap() {
        return perPaymentCap != null ? perPaymentCap : new BigDecimal("300.00");
    }

    public String getTppId() {
        return tppId;
    }

    public String buildVrpConsentRequestJson() {
        Instant expiry = Instant.now(ConsentBuilder.FIXED_CLOCK).plus(validDays, ChronoUnit.DAYS);
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("PsuId", psuId);
        ObjectNode limit = data.putObject("Limit");
        limit.put("Amount", monthlyCap.toPlainString());
        limit.put("Currency", currency);
        data.put("ExpiryDateTime", expiry.toString());
        if (perPaymentCap != null) {
            data.put("PerPaymentCapAmount", perPaymentCap.toPlainString());
            data.put("MonthlyCapAmount", monthlyCap.toPlainString());
        }
        return root.toString();
    }

    public String buildVrpPaymentRequestJson(String consentId, String amount, String cur) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode data = root.putObject("Data");
        data.put("ConsentId", consentId);
        ObjectNode amt = data.putObject("InstructedAmount");
        amt.put("Amount", new BigDecimal(amount).toPlainString());
        amt.put("Currency", cur);
        return root.toString();
    }

    public static String nonZeroTraceparent() {
        byte[] trace = new byte[16];
        byte[] span = new byte[8];
        do {
            RANDOM.nextBytes(trace);
        } while (isAllZero(trace));
        do {
            RANDOM.nextBytes(span);
        } while (isAllZero(span));
        return "00-" + HexFormat.of().formatHex(trace) + "-" + HexFormat.of().formatHex(span) + "-01";
    }

    public static String dpopJwkThumbprint() {
        try {
            return DPOP_EC_KEY.computeThumbprint().toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute DPoP JWK thumbprint", ex);
        }
    }

    public static String issueDpopProof(String method, String htu, String accessToken) {
        return issueDpopProof(method, htu, accessToken, UUID.randomUUID().toString());
    }

    public static String issueDpopProof(String method, String htu, String accessToken, String jti) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String ath = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(digest.digest(accessToken.getBytes(StandardCharsets.UTF_8)));
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(jti)
                .claim("htm", method)
                .claim("htu", htu)
                .claim("ath", ath)
                .issueTime(new Date())
                .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(new JOSEObjectType("dpop+jwt"))
                .jwk(DPOP_EC_KEY.toPublicJWK())
                .build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new ECDSASigner(DPOP_EC_KEY));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign DPoP proof", ex);
        }
    }

    private static ECKey generateDpopKey() {
        try {
            return new ECKeyGenerator(Curve.P_256).keyID("opf-dpop-1").generate();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate DPoP EC key", ex);
        }
    }

    private static boolean isAllZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }
}
