package com.marketguard.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Resolves the originating client address for per-client limits.
 *
 * <p>Only when at least one trusted reverse proxy is configured
 * (marketguard.security.trusted-proxies) do we look at X-Forwarded-For. Each standard reverse proxy
 * appends the connecting peer's IP to X-Forwarded-For while its own IP appears as
 * {@link HttpServletRequest#getRemoteAddr()}, so with {@code N} trusted proxies the originating
 * client sits {@code N} hops from the right end of the chain. A short or missing header falls back
 * to the socket address, which cannot be spoofed into a fresh bucket.
 */
final class ClientAddressResolver {

    private ClientAddressResolver() {
    }

    static String resolve(HttpServletRequest request, int trustedProxies) {
        String remoteAddr = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        int trustedHops = Math.max(trustedProxies, 0);
        if (trustedHops == 0) {
            return remoteAddr;
        }
        List<String> chain = collectForwardedChain(request);
        int index = chain.size() - trustedHops;
        if (index < 0) {
            return remoteAddr;
        }
        return chain.get(index);
    }

    private static List<String> collectForwardedChain(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers == null) {
            return List.of();
        }
        List<String> chain = new ArrayList<>();
        while (headers.hasMoreElements()) {
            String value = headers.nextElement();
            if (value == null || value.isBlank()) {
                continue;
            }
            for (String entry : value.split(",")) {
                String trimmed = entry.trim();
                if (!trimmed.isEmpty()) {
                    chain.add(trimmed);
                }
            }
        }
        return chain;
    }
}
