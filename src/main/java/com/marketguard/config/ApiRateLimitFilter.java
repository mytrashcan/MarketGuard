package com.marketguard.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Small bounded per-client fixed-window limiter for the operator read API.
 *
 * <p>Client identity comes from {@link ClientAddressResolver} (socket address, or the
 * X-Forwarded-For chain past the configured trusted proxies). Counters live in a bounded
 * {@link FixedWindowCounter}.
 */
@Component
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final MarketGuardSecurityProperties properties;
    private final Clock clock;
    private final FixedWindowCounter windows = new FixedWindowCounter(MAX_TRACKED_CLIENTS);

    public ApiRateLimitFilter(MarketGuardSecurityProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.enabled() || !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long currentMinute = clock.instant().getEpochSecond() / 60;
        String client = ClientAddressResolver.resolve(request, properties.trustedProxies());
        if (!windows.tryAcquire(client, currentMinute, properties.requestsPerMinute())) {
            long retryAfter = 60 - (clock.instant().getEpochSecond() % 60);
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", Long.toString(retryAfter));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
