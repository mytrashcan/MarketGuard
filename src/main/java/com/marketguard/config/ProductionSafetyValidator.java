package com.marketguard.config;

import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Fails startup when a data-collecting or production process has unsafe configuration. */
@Component
public class ProductionSafetyValidator {

    private static final int MINIMUM_PASSWORD_LENGTH = 16;
    private static final Pattern OPERATOR_USERNAME = Pattern.compile("[A-Za-z0-9._@-]{3,64}");
    private static final Pattern LOOPBACK_V4 = Pattern.compile("127(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}");

    private final Environment environment;
    private final MarketGuardSecurityProperties security;
    private final CollectorProperties collector;
    private final TossApiProperties toss;

    public ProductionSafetyValidator(Environment environment,
                                     MarketGuardSecurityProperties security,
                                     CollectorProperties collector,
                                     TossApiProperties toss) {
        this.environment = environment;
        this.security = security;
        this.collector = collector;
        this.toss = toss;
    }

    @PostConstruct
    void validate() {
        if (collector.enabled()) {
            requireText(toss.clientId(), "TOSS_CLIENT_ID is required when the collector is enabled");
            requireText(toss.clientSecret(), "TOSS_CLIENT_SECRET is required when the collector is enabled");
        }

        if (security.enabled()) {
            requireText(security.username(), "The operator username is required when security is enabled");
            requireText(security.password(), "The operator password is required when security is enabled");
            if (!OPERATOR_USERNAME.matcher(security.username()).matches()) {
                throw new IllegalStateException("The operator username has an invalid format");
            }
            if (security.password().length() < MINIMUM_PASSWORD_LENGTH) {
                throw new IllegalStateException("The operator password must contain at least 16 characters");
            }
            if (security.password().chars().anyMatch(Character::isISOControl)) {
                throw new IllegalStateException("The operator password must not contain control characters");
            }
            validateOrigins();
        }

        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            requireHttps(toss.baseUrl(), "Toss market-data base URL");
            requireHttps(toss.authUrl(), "Toss authentication URL");
        }

        validateBindAddress();
    }

    /**
     * Anonymous reads and the H2 console are only acceptable when nothing outside this host can reach them.
     * A container must listen on 0.0.0.0, so Compose (which publishes the port on host loopback only) declares
     * that with {@code marketguard.security.loopback-published}; a bare JVM has to bind loopback itself.
     */
    private void validateBindAddress() {
        String address = environment.getProperty("server.address");
        if (isLoopback(address)) {
            return;
        }
        String shown = StringUtils.hasText(address) ? address : "all interfaces";
        if (environment.getProperty("spring.h2.console.enabled", Boolean.class, false)) {
            throw new IllegalStateException("The H2 console must not be exposed on " + shown
                    + "; bind SERVER_ADDRESS to 127.0.0.1 or disable spring.h2.console.enabled");
        }
        if (!security.enabled()
                && !environment.getProperty("marketguard.security.loopback-published", Boolean.class, false)) {
            throw new IllegalStateException("Anonymous reads (MARKETGUARD_SECURITY_ENABLED=false) must not listen on "
                    + shown + "; bind SERVER_ADDRESS to 127.0.0.1, enable security, or set "
                    + "MARKETGUARD_SECURITY_LOOPBACK_PUBLISHED=true when a container port is published on "
                    + "host loopback only");
        }
    }

    static boolean isLoopback(String address) {
        if (!StringUtils.hasText(address)) {
            return false;
        }
        String host = address.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        return host.equals("localhost") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1")
                || LOOPBACK_V4.matcher(host).matches();
    }

    private void validateOrigins() {
        if (security.allowedOrigins().isEmpty()) {
            throw new IllegalStateException("At least one trusted WebSocket origin is required");
        }
        for (String origin : security.allowedOrigins()) {
            requireText(origin, "Trusted WebSocket origins must not be blank");
            if (origin.contains("*")) {
                throw new IllegalStateException("Wildcard WebSocket origins are not allowed");
            }
            URI parsed = URI.create(origin);
            if (parsed.getScheme() == null || parsed.getHost() == null
                    || parsed.getUserInfo() != null || parsed.getRawQuery() != null || parsed.getRawFragment() != null
                    || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty())) {
                throw new IllegalStateException("Trusted WebSocket origins must be absolute origins");
            }
            boolean localHttp = parsed.getScheme().equalsIgnoreCase("http")
                    && (parsed.getHost().equalsIgnoreCase("localhost") || parsed.getHost().equals("127.0.0.1"));
            if (!parsed.getScheme().equalsIgnoreCase("https") && !localHttp) {
                throw new IllegalStateException("Non-local trusted origins must use HTTPS");
            }
        }
    }

    private static void requireHttps(String value, String name) {
        URI uri = URI.create(value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IllegalStateException(name + " must use HTTPS");
        }
    }

    private static void requireText(String value, String message) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(message);
        }
    }
}
