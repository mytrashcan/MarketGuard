package com.marketguard.config;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/** Operator authentication and browser security headers. */
@Configuration
public class SecurityConfig {

    private static final String PRODUCTION_CONTENT_SECURITY_POLICY = "default-src 'self'; "
            + "script-src 'self' https://cdn.jsdelivr.net https://unpkg.com; "
            + "style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; "
            + "object-src 'none'; base-uri 'self'; form-action 'none'; frame-ancestors 'none'";
    private static final String LOCAL_CONTENT_SECURITY_POLICY = "default-src 'self'; "
            + "script-src 'self' 'unsafe-inline' 'unsafe-eval' https://cdn.jsdelivr.net https://unpkg.com; "
            + "style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; "
            + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'";

    @Bean
    SecurityFilterChain applicationSecurity(HttpSecurity http,
                                            MarketGuardSecurityProperties properties,
                                            Clock clock) throws Exception {
        AuthFailureThrottleFilter authFailureThrottleFilter = new AuthFailureThrottleFilter(properties, clock);
        OperatorTokenFilter operatorTokenFilter = new OperatorTokenFilter(properties);
        ApiRateLimitFilter apiRateLimitFilter = new ApiRateLimitFilter(properties, clock);
        CookieCsrfTokenRepository csrfTokenRepository = csrfTokenRepository(properties);

        http.csrf(csrf -> {
                    csrf.csrfTokenRepository(csrfTokenRepository);
                    if (!properties.enabled()) {
                        csrf.ignoringRequestMatchers("/h2-console/**");
                    }
                })
                .cors(cors -> cors.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> {
                    headers.contentSecurityPolicy(csp -> csp.policyDirectives(properties.enabled()
                                    ? PRODUCTION_CONTENT_SECURITY_POLICY
                                    : LOCAL_CONTENT_SECURITY_POLICY))
                            .permissionsPolicyHeader(
                                    permissions -> permissions.policy("camera=(), microphone=(), geolocation=()"))
                            .frameOptions(frame -> {
                                if (properties.enabled()) {
                                    frame.deny();
                                } else {
                                    frame.sameOrigin();
                                }
                            });
                    if (properties.enabled()) {
                        headers.httpStrictTransportSecurity(hsts -> hsts
                                .maxAgeInSeconds(31_536_000)
                                .includeSubDomains(true));
                    } else {
                        headers.httpStrictTransportSecurity(hsts -> hsts.disable());
                    }
                })
                // Same-position filters keep insertion order: the failure throttle must wrap both the
                // operator token check and HTTP Basic so that their 401s are counted.
                .addFilterBefore(authFailureThrottleFilter, BasicAuthenticationFilter.class)
                .addFilterBefore(operatorTokenFilter, BasicAuthenticationFilter.class)
                .addFilterBefore(apiRateLimitFilter, BasicAuthenticationFilter.class);

        if (properties.enabled()) {
            http.authorizeHttpRequests(authorize -> authorize
                            .requestMatchers("/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                            .anyRequest().authenticated())
                    .httpBasic(basic -> basic.authenticationEntryPoint((request, response, exception) -> {
                        response.setHeader("WWW-Authenticate", "Basic realm=\"marketguard\"");
                        writeAuthenticationRequired(response);
                    }));
        } else {
            // 로컬 모드의 쓰기도 인증 실패는 401로 알린다. 403은 CSRF 실패에만 쓰이므로
            // 대시보드가 "운영자 토큰 입력"과 "CSRF 토큰 재발급"을 구분할 수 있다.
            http.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(
                            (request, response, exception) -> writeAuthenticationRequired(response)))
                    .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers(HttpMethod.PATCH, "/api/cases/*/status").authenticated()
                    .requestMatchers(HttpMethod.POST, "/api/cases/*/notes").authenticated()
                    .anyRequest().permitAll());
        }
        return http.build();
    }

    private static void writeAuthenticationRequired(jakarta.servlet.http.HttpServletResponse response)
            throws java.io.IOException {
        response.setStatus(401);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"code\":\"AUTHENTICATION_REQUIRED\",\"message\":\"Authentication is required\"}");
    }

    static CookieCsrfTokenRepository csrfTokenRepository(MarketGuardSecurityProperties properties) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie
                .sameSite("Lax")
                .secure(properties.enabled()));
        return repository;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService operatorUsers(MarketGuardSecurityProperties properties, PasswordEncoder encoder) {
        if (!properties.enabled()) {
            return new InMemoryUserDetailsManager();
        }
        return new InMemoryUserDetailsManager(User.withUsername(properties.username())
                .password(encoder.encode(properties.password()))
                .roles("OPERATOR")
                .build());
    }
}
