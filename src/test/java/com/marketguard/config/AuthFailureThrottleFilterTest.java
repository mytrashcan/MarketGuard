package com.marketguard.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthFailureThrottleFilterTest {

    private static final int LIMIT = AuthFailureThrottleFilter.MAX_FAILURES_PER_MINUTE;

    @Test
    void blocksAClientAfterRepeatedAuthenticationFailures() throws Exception {
        AuthFailureThrottleFilter filter = filter(0);

        for (int attempt = 0; attempt < LIMIT; attempt++) {
            assertThat(invoke(filter, "192.0.2.1", null, 401).getStatus()).isEqualTo(401);
        }

        MockHttpServletResponse blocked = invoke(filter, "192.0.2.1", null, 200);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isEqualTo("30");
        assertThat(blocked.getContentAsString()).contains("RATE_LIMITED").doesNotContain("192.0.2.1");
        assertThat(invoke(filter, "192.0.2.2", null, 200).getStatus()).isEqualTo(200);
    }

    @Test
    void neverCountsSuccessfulOrForbiddenRequests() throws Exception {
        AuthFailureThrottleFilter filter = filter(0);

        for (int attempt = 0; attempt < LIMIT * 3; attempt++) {
            assertThat(invoke(filter, "192.0.2.1", null, 200).getStatus()).isEqualTo(200);
            assertThat(invoke(filter, "192.0.2.1", null, 403).getStatus()).isEqualTo(403);
        }
    }

    @Test
    void doesNotCountAnonymousChallenges() throws Exception {
        AuthFailureThrottleFilter filter = filter(0);

        for (int attempt = 0; attempt < LIMIT * 3; attempt++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
            request.setRemoteAddr("192.0.2.1");
            assertThat(run(filter, request, 401).getStatus()).isEqualTo(401);
        }
        assertThat(invoke(filter, "192.0.2.1", null, 200).getStatus()).isEqualTo(200);
    }

    @Test
    void countsFailuresPerForwardedClientBehindTrustedProxy() throws Exception {
        AuthFailureThrottleFilter filter = filter(1);

        // Standard reverse proxy appends the connecting client IP; its own IP is remoteAddr.
        for (int attempt = 0; attempt < LIMIT; attempt++) {
            invoke(filter, "10.0.0.1", "203.0.113.7", 401);
        }

        assertThat(invoke(filter, "10.0.0.1", "203.0.113.7", 200).getStatus()).isEqualTo(429);
        assertThat(invoke(filter, "10.0.0.1", "203.0.113.9", 200).getStatus()).isEqualTo(200);
    }

    @Test
    void cannotBypassThrottleBySpoofingLeftSideOfForwardedFor() throws Exception {
        AuthFailureThrottleFilter filter = filter(1);

        for (int attempt = 0; attempt < LIMIT; attempt++) {
            invoke(filter, "10.0.0.1", "198.51.100." + attempt + ", 203.0.113.7", 401);
        }

        assertThat(invoke(filter, "10.0.0.1", "198.51.100.99, 203.0.113.7", 200).getStatus()).isEqualTo(429);
    }

    private static AuthFailureThrottleFilter filter(int trustedProxies) {
        MarketGuardSecurityProperties properties = new MarketGuardSecurityProperties(
                false, "", "", "", List.of(), 120, trustedProxies);
        return new AuthFailureThrottleFilter(properties,
                Clock.fixed(Instant.parse("2026-07-15T00:00:30Z"), ZoneOffset.UTC));
    }

    private static MockHttpServletResponse invoke(AuthFailureThrottleFilter filter, String remoteAddress,
                                                  String forwardedFor, int downstreamStatus) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/cases/1/status");
        request.setRemoteAddr(remoteAddress);
        request.addHeader(OperatorTokenFilter.HEADER_NAME, "guess");
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return run(filter, request, downstreamStatus);
    }

    private static MockHttpServletResponse run(AuthFailureThrottleFilter filter, MockHttpServletRequest request,
                                               int downstreamStatus) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                ((HttpServletResponse) res).setStatus(downstreamStatus);
            }
        });
        return response;
    }
}
