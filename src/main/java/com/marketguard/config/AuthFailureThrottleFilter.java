package com.marketguard.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Throttles credential guessing: a client that has collected {@value #MAX_FAILURES_PER_MINUTE}
 * {@code 401} responses in the current minute gets {@code 429} until the window rolls over.
 *
 * <p>Runs first in the security chain, on every path and whether or not HTTP Basic is enabled,
 * so wrong {@code X-Operator-Token} values and wrong Basic credentials are both counted. Only a
 * {@code 401} for a request that actually carried credentials counts: the anonymous Basic
 * challenge a browser receives before its login prompt, and successful requests, never do.
 */
@Component
public class AuthFailureThrottleFilter extends OncePerRequestFilter {

    static final int MAX_FAILURES_PER_MINUTE = 10;
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final MarketGuardSecurityProperties properties;
    private final Clock clock;
    private final FixedWindowCounter failures = new FixedWindowCounter(MAX_TRACKED_CLIENTS);

    public AuthFailureThrottleFilter(MarketGuardSecurityProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long epochSecond = clock.instant().getEpochSecond();
        long currentMinute = epochSecond / 60;
        String client = ClientAddressResolver.resolve(request, properties.trustedProxies());
        if (failures.isAtLimit(client, currentMinute, MAX_FAILURES_PER_MINUTE)) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", Long.toString(60 - (epochSecond % 60)));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests\"}");
            return;
        }
        boolean presentedCredentials = request.getHeader(HttpHeaders.AUTHORIZATION) != null
                || request.getHeader(OperatorTokenFilter.HEADER_NAME) != null;
        filterChain.doFilter(request, response);
        if (presentedCredentials && response.getStatus() == HttpStatus.UNAUTHORIZED.value()) {
            failures.record(client, currentMinute);
        }
    }
}
