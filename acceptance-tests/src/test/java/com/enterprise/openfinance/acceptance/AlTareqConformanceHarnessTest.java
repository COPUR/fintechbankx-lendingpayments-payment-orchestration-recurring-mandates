package com.enterprise.openfinance.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;

@Tag("unit")
class AlTareqConformanceHarnessTest {

    @Test
    void loadsAlTareqProfileAndWritesStructuredReportWithExecutionMode(@TempDir Path tempDir) throws Exception {
        Path report = tempDir.resolve("al-tareq-conformance-report.json");
        AlTareqConformanceHarness harness = new AlTareqConformanceHarness(report);

        assertThat(harness.profileVersion()).isEqualTo("v2.1");
        assertThat(harness.supportsProfile("v2.1")).isTrue();
        assertThat(harness.supportsProfile("v9.9")).isFalse();

        harness.recordResult(
                "OF-J2",
                AlTareqConformanceHarness.ExecutionMode.LIVE_SUT,
                true,
                2,
                403,
                400,
                "Revoked"
        );
        assertThat(Files.isRegularFile(report)).isTrue();
        String json = Files.readString(report);
        assertThat(json)
                .contains("\"profile\" : \"v2.1\"")
                .contains("\"journeyId\" : \"OF-J2\"")
                .contains("\"executionMode\" : \"LIVE_SUT\"")
                .contains("\"status\" : \"PASSED\"");
    }

    @Test
    void rejectsMissingOrMismatchedFapiInteractionIdAndMissingNoStore() {
        HttpResponse<String> missingHeaderResp = fakeResponse(
                201,
                Map.of("Content-Type", List.of("application/json"))
        );
        assertThatThrownBy(() ->
                AlTareqConformanceHarness.assertFapiResponseHeaders(missingHeaderResp, "ix-123", true)
        ).isInstanceOf(AssertionFailedError.class);

        HttpResponse<String> mismatchedResp = fakeResponse(
                201,
                Map.of(
                        "X-FAPI-Interaction-ID", List.of("wrong-ix"),
                        "Cache-Control", List.of("no-store")
                )
        );
        assertThatThrownBy(() ->
                AlTareqConformanceHarness.assertFapiResponseHeaders(mismatchedResp, "ix-123", true)
        ).isInstanceOf(AssertionFailedError.class);

        HttpResponse<String> missingCacheControlResp = fakeResponse(
                201,
                Map.of("X-FAPI-Interaction-ID", List.of("ix-123"))
        );
        assertThatThrownBy(() ->
                AlTareqConformanceHarness.assertFapiResponseHeaders(missingCacheControlResp, "ix-123", true)
        ).isInstanceOf(AssertionFailedError.class);

        HttpResponse<String> validResp = fakeResponse(
                201,
                Map.of(
                        "X-FAPI-Interaction-ID", List.of("ix-123"),
                        "Cache-Control", List.of("no-store, max-age=0"),
                        "Content-Type", List.of("application/json")
                )
        );
        AlTareqConformanceHarness.assertFapiResponseHeaders(validResp, "ix-123", true);
    }

    @Test
    void validatesSeededComposeJwksWireMockMappingExists() throws Exception {
        Path jwksMapping = Path.of("../docker/al-tareq-harness/mappings/jwks.json");
        if (!Files.isRegularFile(jwksMapping)) {
            jwksMapping = Path.of("docker/al-tareq-harness/mappings/jwks.json");
        }
        assertThat(Files.isRegularFile(jwksMapping))
                .as("Compose WireMock JWKS mapping must be seeded at %s", jwksMapping)
                .isTrue();

        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(Files.readString(jwksMapping));
        assertThat(root.path("request").path("method").asText()).isEqualTo("GET");
        assertThat(root.path("request").path("urlPath").asText()).isEqualTo("/.well-known/jwks.json");
        assertThat(root.path("response").path("status").asInt()).isEqualTo(200);

        JsonNode jwks = mapper.readTree(root.path("response").path("body").asText());
        assertThat(jwks.path("keys").isArray()).isTrue();
        assertThat(jwks.path("keys").size()).isGreaterThanOrEqualTo(1);
        assertThat(jwks.path("keys").get(0).path("kty").asText()).isEqualTo("RSA");
    }

    private static HttpResponse<String> fakeResponse(int status, Map<String, List<String>> headersMap) {
        HttpHeaders headers = HttpHeaders.of(headersMap, (k, v) -> true);
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:8080/test")).GET().build();
        return new HttpResponse<>() {
            @Override
            public int statusCode() {
                return status;
            }

            @Override
            public HttpRequest request() {
                return req;
            }

            @Override
            public Optional<HttpResponse<String>> previousResponse() {
                return Optional.empty();
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public String body() {
                return "{}";
            }

            @Override
            public Optional<SSLSession> sslSession() {
                return Optional.empty();
            }

            @Override
            public URI uri() {
                return req.uri();
            }

            @Override
            public HttpClient.Version version() {
                return HttpClient.Version.HTTP_1_1;
            }
        };
    }
}
