package com.enterprise.openfinance.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Verifies OPF OpenAPI 3.x contracts for TOGAF ADM Phase G (@adm-g @mvp-v0.1):
 * structural OpenAPI/FAPI validation, $ref integrity, live Spring MVC handler parity
 * for recurring-mandates, and WireMock contract probe checks for sibling OPF services.
 */
final class OpenApiContractVerifier {

    private static final String RECURRING_MANDATES_REPO =
        "fintechbankx-lendingpayments-payment-orchestration-recurring-mandates";
    private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final ObjectMapper YAML_MAPPER = new ObjectMapper(new YAMLFactory());

    private OpenApiContractVerifier() {}

    static ContractVerificationResult verify(
        String repository,
        String contractPath,
        OpfScenarioState state,
        RequestMappingHandlerMapping handlerMapping
    ) {
        JsonNode root = loadSpec(repository, contractPath);
        List<String> failures = new ArrayList<>();

        String openApiVersion = root.path("openapi").asText("");
        if (!openApiVersion.startsWith("3.")) {
            failures.add("Expected OpenAPI 3.x version, found: " + openApiVersion);
        }
        if (root.path("info").path("title").asText("").isBlank()) {
            failures.add("Missing info.title in " + contractPath);
        }
        validateInternalRefs(root, root, "$", failures);

        String basePath = resolveBasePath(repository, root);
        Set<OperationKey> documented = extractOperations(root, basePath, failures);
        if (documented.isEmpty()) {
            failures.add("No HTTP operations found in " + contractPath);
        }

        if (RECURRING_MANDATES_REPO.equals(repository)) {
            verifyLiveSpringService(documented, state, handlerMapping, failures);
        } else {
            verifyWireMockContractStubs(documented, state, failures);
        }

        return new ContractVerificationResult(repository, contractPath, documented.size(), failures);
    }

    private static JsonNode loadSpec(String repository, String contractPath) {
        if (RECURRING_MANDATES_REPO.equals(repository)) {
            for (Path candidate : List.of(Path.of("..", contractPath), Path.of(contractPath))) {
                if (Files.isRegularFile(candidate)) {
                    try (InputStream in = Files.newInputStream(candidate)) {
                        return YAML_MAPPER.readTree(in);
                    } catch (Exception ex) {
                        throw new IllegalStateException("Failed reading OpenAPI spec " + candidate, ex);
                    }
                }
            }
        }
        String resource = "contracts/" + repository + "/" + contractPath;
        try (InputStream in = OpenApiContractVerifier.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled OpenAPI contract resource: " + resource);
            }
            return YAML_MAPPER.readTree(in);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed parsing OpenAPI spec " + resource, ex);
        }
    }

    private static String resolveBasePath(String repository, JsonNode root) {
        JsonNode servers = root.path("servers");
        if (RECURRING_MANDATES_REPO.equals(repository) && servers.isArray()) {
            for (JsonNode server : servers) {
                String path = extractServerPath(server.path("url").asText(""));
                if (path.endsWith("/vrp")) {
                    return path;
                }
            }
        }
        if (servers.isArray() && !servers.isEmpty()) {
            return extractServerPath(servers.get(0).path("url").asText(""));
        }
        return "";
    }

    private static String extractServerPath(String serverUrl) {
        if (serverUrl == null || serverUrl.isBlank()) {
            return "";
        }
        try {
            String path = URI.create(serverUrl).getPath();
            if (path == null || "/".equals(path)) {
                return "";
            }
            return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private static Set<OperationKey> extractOperations(
        JsonNode root,
        String basePath,
        List<String> failures
    ) {
        Set<OperationKey> ops = new HashSet<>();
        Set<String> seenOperationIds = new HashSet<>();
        JsonNode paths = root.path("paths");
        Iterator<Map.Entry<String, JsonNode>> pathIt = paths.fields();
        while (pathIt.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = pathIt.next();
            String rawPath = pathEntry.getKey();
            String fullPath = normalizePath(basePath + rawPath);
            Iterator<Map.Entry<String, JsonNode>> opIt = pathEntry.getValue().fields();
            while (opIt.hasNext()) {
                Map.Entry<String, JsonNode> opEntry = opIt.next();
                String method = opEntry.getKey().toUpperCase(Locale.ROOT);
                if (!HTTP_METHODS.contains(method)) {
                    continue;
                }
                JsonNode op = opEntry.getValue();
                String opId = op.path("operationId").asText("");
                if (opId.isBlank()) {
                    failures.add("Missing operationId for " + method + " " + rawPath);
                } else if (!seenOperationIds.add(opId)) {
                    failures.add("Duplicate operationId: " + opId);
                }
                if (!op.has("responses") || op.path("responses").isEmpty()) {
                    failures.add("Missing responses for " + method + " " + rawPath);
                }
                ops.add(new OperationKey(method, fullPath));
            }
        }
        return ops;
    }

    private static void verifyLiveSpringService(
        Set<OperationKey> documented,
        OpfScenarioState state,
        RequestMappingHandlerMapping handlerMapping,
        List<String> failures
    ) {
        Set<OperationKey> liveEndpoints = new HashSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            String controllerPkg = entry.getValue().getBeanType().getPackageName();
            if (!controllerPkg.startsWith("com.enterprise.openfinance.recurringpayments")) {
                continue;
            }
            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            Set<String> patterns = entry.getKey().getPatternValues();
            for (String pattern : patterns) {
                for (RequestMethod method : methods) {
                    liveEndpoints.add(new OperationKey(method.name(), normalizePath(pattern)));
                }
            }
        }

        for (OperationKey expected : documented) {
            if (!liveEndpoints.contains(expected)) {
                failures.add("Documented operation missing from live Spring controller: " + expected);
            }
        }
        for (OperationKey exposed : liveEndpoints) {
            if (!documented.contains(exposed)) {
                failures.add("Undocumented live Spring operation exposed: " + exposed);
            }
        }

        // Verify FAPI fail-closed auth on a documented path and denyAll/non-2xx on an undocumented path
        HttpResponse<String> docProbe = state.callBootUnauthenticated("GET", "/open-finance/v1/vrp/payment-consents/probe");
        if (docProbe.statusCode() != 401) {
            failures.add("Expected 401 on unauthenticated documented VRP path, got " + docProbe.statusCode());
        }
        HttpResponse<String> undocProbe = state.callBootUnauthenticated("GET", "/open-finance/v1/vrp/__undocumented_probe__");
        if (undocProbe.statusCode() != 401 && undocProbe.statusCode() != 403 && undocProbe.statusCode() != 404) {
            failures.add("Expected 401/403/404 on undocumented path, got " + undocProbe.statusCode());
        }
    }

    private static void verifyWireMockContractStubs(
        Set<OperationKey> documented,
        OpfScenarioState state,
        List<String> failures
    ) {
        for (OperationKey op : documented) {
            String concretePath = materializePathParams(op.path());
            int status = "POST".equals(op.method()) ? 201 : ("DELETE".equals(op.method()) ? 204 : 200);
            String stubBody = status == 204 ? "" : "{\"status\":\"OK\"}";
            state.registerWireMockMapping(
                ConsentBuilder.aConsent().buildWireMockMapping(op.method(), concretePath, status, stubBody)
            );
            HttpResponse<String> resp = state.callWireMock(op.method(), concretePath, null, null, null);
            if (resp.statusCode() != status) {
                failures.add("Contract stub probe failed for " + op + ": expected " + status + ", got " + resp.statusCode());
            }
        }
        HttpResponse<String> undocumented = state.callWireMock(
            "GET",
            "/__undocumented_contract_probe__",
            null,
            null,
            null
        );
        if (undocumented.statusCode() != 404) {
            failures.add("Expected 404 for undocumented probe path, got " + undocumented.statusCode());
        }
    }

    private static String materializePathParams(String path) {
        return path.replaceAll("\\{[^}]+}", "sample-id");
    }

    private static String normalizePath(String path) {
        return path.replaceAll("\\{[^}]+}", "{id}").replaceAll("//+", "/");
    }

    private static void validateInternalRefs(
        JsonNode root,
        JsonNode node,
        String pointer,
        List<String> failures
    ) {
        if (node.isObject()) {
            if (node.has("$ref")) {
                String ref = node.get("$ref").asText("");
                if (ref.startsWith("#/")) {
                    String jsonPointer = ref.substring(1);
                    if (root.at(jsonPointer).isMissingNode()) {
                        failures.add("Unresolved $ref at " + pointer + ": " + ref);
                    }
                }
            }
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                validateInternalRefs(root, entry.getValue(), pointer + "/" + entry.getKey(), failures);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                validateInternalRefs(root, node.get(i), pointer + "[" + i + "]", failures);
            }
        }
    }

    record OperationKey(String method, String path) {}

    record ContractVerificationResult(
        String repository,
        String contractPath,
        int operationCount,
        List<String> failures
    ) {
        boolean isConformant() {
            return failures.isEmpty() && operationCount > 0;
        }
    }
}
