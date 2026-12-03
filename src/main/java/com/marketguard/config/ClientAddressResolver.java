package com.marketguard.config;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves the originating client address for per-client limits.
 *
 * <p>Only when at least one trusted reverse proxy is configured
 * (marketguard.security.trusted-proxies) do we look at X-Forwarded-For; we then walk the chain
 * from right to left past the trusted hops. A short or missing header falls back to the socket
 * address, which cannot be spoofed into a fresh bucket.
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
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) {
            return remoteAddr;
        }
        String[] chain = forwardedFor.split(",");
        int index = chain.length - trustedHops - 1;
        if (index < 0) {
            return remoteAddr;
        }
        String candidate = chain[index].trim();
        return candidate.isEmpty() ? remoteAddr : candidate;
    }
}
