package com.enterprise.openfinance.recurringpayments.infrastructure.cop;

import com.enterprise.openfinance.recurringpayments.domain.exception.CopUnavailableException;
import com.enterprise.openfinance.recurringpayments.domain.model.CopMatchStatus;
import com.enterprise.openfinance.recurringpayments.domain.model.CopVerificationResult;
import com.enterprise.openfinance.recurringpayments.domain.port.out.ConfirmationOfPayeePort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

/**
 * Bounded fail-closed HTTP client for external Confirmation of Payee service.
 */
public class HttpConfirmationOfPayeeAdapter implements ConfirmationOfPayeePort {

    private final URI endpointUri;
    private final Duration timeout;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public HttpConfirmationOfPayeeAdapter(String serviceUrl, int timeoutMs, ObjectMapper objectMapper) {
        if (serviceUrl == null || serviceUrl.isBlank()) {
            throw new IllegalStateException("COP_SERVICE_URL is required when openfinance.cop.mode=http");
        }
        URI parsed = URI.create(serviceUrl.trim().replaceAll("/+$", ""));
        String scheme = parsed.getScheme() != null ? parsed.getScheme().toLowerCase(Locale.ROOT) : "";
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalStateException("COP_SERVICE_URL must use http or https scheme");
        }
        this.endpointUri = URI.create(parsed + "/confirmation-of-payee/confirmation");
        this.timeout = Duration.ofMillis(Math.max(250, timeoutMs));
        this.httpClient = HttpClient.newBuilder().connectTimeout(this.timeout).build();
        this.objectMapper = objectMapper;
    }

    @Override
    public CopVerificationResult verify(String payeeName, String payeeIban, String currency) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            ObjectNode data = root.putObject("Data");
            data.put("PayeeName", payeeName);
            data.put("Iban", payeeIban);
            data.put("Currency", currency);

            HttpRequest request = HttpRequest.newBuilder(endpointUri)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(root)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new CopUnavailableException("CoP verification failed with status " + response.statusCode());
            }

            JsonNode body = objectMapper.readTree(response.body());
            JsonNode resData = body.path("Data");
            String rawMatch = resData.path("MatchResult").asText("");
            CopMatchStatus status = switch (rawMatch.trim().toLowerCase(Locale.ROOT)) {
                case "match" -> CopMatchStatus.MATCH;
                case "close" -> CopMatchStatus.CLOSE;
                case "no" -> CopMatchStatus.NO;
                default -> throw new CopUnavailableException("Malformed CoP MatchResult: " + rawMatch);
            };
            String checkId = resData.path("CheckId").asText("COP-HTTP-" + UUID.randomUUID());
            String matchedName = resData.path("MatchedName").asText(null);
            return new CopVerificationResult(status, checkId, matchedName);
        } catch (CopUnavailableException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CopUnavailableException("Confirmation of Payee call failed", ex);
        }
    }
}
