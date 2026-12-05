package com.enterprise.openfinance.runtime;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Resolves public external URLs solely from environment configuration (PUBLIC_BASE_URL)
 * or allowlisted proxy forwarding headers when explicitly trusted.
 */
@Component
public class PublicUrlResolver {

    private static final Pattern SAFE_HOST_PORT =
            Pattern.compile("^[a-zA-Z0-9.-]+(:[0-9]{1,5})?$");

    private final String publicBaseUrl;
    private final boolean trustForwardedHeaders;

    public PublicUrlResolver(
            @Value("${openfinance.public-base-url:}") String publicBaseUrl,
            @Value("${openfinance.trust-forwarded-headers:false}") boolean trustForwardedHeaders
    ) {
        this.publicBaseUrl = normalizeBase(publicBaseUrl);
        this.trustForwardedHeaders = trustForwardedHeaders;
    }

    public String publicUrl(String path, String forwardedProto, String forwardedHost) {
        String cleanPath = normalizePath(path);
        if (!publicBaseUrl.isBlank()) {
            return publicBaseUrl + cleanPath;
        }
        if (trustForwardedHeaders && forwardedProto != null && forwardedHost != null) {
            String proto = forwardedProto.trim().toLowerCase(Locale.ROOT);
            String host = forwardedHost.trim();
            if (("http".equals(proto) || "https".equals(proto))
                    && SAFE_HOST_PORT.matcher(host).matches()) {
                return proto + "://" + host + cleanPath;
            }
        }
        return cleanPath;
    }

    private static String normalizeBase(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String normalizePath(String path) {
        Objects.requireNonNull(path, "path must not be null");
        String trimmed = path.trim();
        if (trimmed.isEmpty()) {
            return "/";
        }
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }
}
