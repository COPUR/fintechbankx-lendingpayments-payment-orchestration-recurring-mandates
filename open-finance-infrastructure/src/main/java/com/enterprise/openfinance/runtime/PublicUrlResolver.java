package com.enterprise.openfinance.runtime;

import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Resolves public external URLs solely from environment configuration (PUBLIC_BASE_URL)
 * or trusted proxy forwarding headers, never from hardcoded hosts or literal ports.
 */
@Component
public class PublicUrlResolver {

    private final String publicBaseUrl;

    public PublicUrlResolver(@Value("${openfinance.public-base-url:}") String publicBaseUrl) {
        this.publicBaseUrl = normalizeBase(publicBaseUrl);
    }

    public String publicUrl(String path, String forwardedProto, String forwardedHost) {
        String cleanPath = normalizePath(path);
        if (!publicBaseUrl.isBlank()) {
            return publicBaseUrl + cleanPath;
        }
        if (forwardedProto != null && !forwardedProto.isBlank()
                && forwardedHost != null && !forwardedHost.isBlank()) {
            return forwardedProto.trim() + "://" + forwardedHost.trim() + cleanPath;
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
