package com.marketguard.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Drives the real security filter chain: wrong credentials are throttled before they reach the check. */
class AuthFailureThrottleIntegrationTest {

    private static final String TOKEN = "throttle-test-operator-token-0123456789";
    private static final int LIMIT = AuthFailureThrottleFilter.MAX_FAILURES_PER_MINUTE;

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static MockHttpServletRequestBuilder statusUpdate(String token, String address) {
        return patch("/api/cases/1/status")
                .with(csrf())
                .with(from(address))
                .header(OperatorTokenFilter.HEADER_NAME, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"REVIEWING\",\"version\":0}");
    }

    @Nested
    @SpringBootTest(properties = {
            "marketguard.security.enabled=false",
            "marketguard.security.operator-token=" + TOKEN
    })
    @AutoConfigureMockMvc
    class LoopbackMode {

        @Autowired
        private MockMvc mockMvc;

        @Test
        void throttlesRepeatedWrongOperatorTokensButNotOtherClients() throws Exception {
            for (int attempt = 0; attempt < LIMIT; attempt++) {
                mockMvc.perform(statusUpdate("wrong-token", "198.51.100.10"))
                        .andExpect(status().isUnauthorized());
            }

            mockMvc.perform(statusUpdate("wrong-token", "198.51.100.10"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().exists("Retry-After"))
                    .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
            // Even the right token is refused for the throttled client until the window rolls over.
            mockMvc.perform(statusUpdate(TOKEN, "198.51.100.10"))
                    .andExpect(status().isTooManyRequests());

            mockMvc.perform(statusUpdate(TOKEN, "198.51.100.11"))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "marketguard.security.enabled=true",
            "marketguard.security.username=operator",
            "marketguard.security.password=a-secure-password",
            "marketguard.security.allowed-origins[0]=https://trusted.example",
            "marketguard.security.requests-per-minute=1000"
    })
    @AutoConfigureMockMvc
    class AuthenticatedMode {

        @Autowired
        private MockMvc mockMvc;

        @Test
        void throttlesRepeatedWrongBasicCredentialsOnNonApiPaths() throws Exception {
            for (int attempt = 0; attempt < LIMIT; attempt++) {
                mockMvc.perform(get("/actuator/info").with(from("198.51.100.20"))
                                .with(httpBasic("operator", "wrong-password-" + attempt)))
                        .andExpect(status().isUnauthorized());
            }

            mockMvc.perform(get("/actuator/info").with(from("198.51.100.20"))
                            .with(httpBasic("operator", "a-secure-password")))
                    .andExpect(status().isTooManyRequests());
            mockMvc.perform(get("/api/anomalies").with(from("198.51.100.21"))
                            .with(httpBasic("operator", "a-secure-password")))
                    .andExpect(status().isOk());
        }

        @Test
        void anonymousChallengesDoNotThrottleALaterLogin() throws Exception {
            for (int attempt = 0; attempt < LIMIT * 2; attempt++) {
                mockMvc.perform(get("/").with(from("198.51.100.30")))
                        .andExpect(status().isUnauthorized());
            }

            mockMvc.perform(get("/api/anomalies").with(from("198.51.100.30"))
                            .with(httpBasic("operator", "a-secure-password")))
                    .andExpect(status().isOk());
        }
    }
}
