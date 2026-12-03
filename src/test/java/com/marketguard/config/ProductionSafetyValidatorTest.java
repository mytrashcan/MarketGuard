package com.marketguard.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionSafetyValidatorTest {

    private static final TossApiProperties VALID_TOSS = new TossApiProperties(
            "https://openapi.tossinvest.com", "https://openapi.tossinvest.com/oauth2/token",
            "client", "secret", List.of("005930"));

    @Test
    void collectorFailsFastWithoutCredentials() {
        ProductionSafetyValidator validator = validator(new MockEnvironment(), disabledSecurity(),
                new CollectorProperties(true, 30_000),
                new TossApiProperties(VALID_TOSS.baseUrl(), VALID_TOSS.authUrl(), "", "", List.of()));

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOSS_CLIENT_ID");
    }

    @Test
    void productionRefusesDisabledAuthenticationWithoutExplicitOptIn() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatThrownBy(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MARKETGUARD_ALLOW_INSECURE_PROD");
    }

    @Test
    void productionAllowsDisabledAuthenticationWithExplicitOptIn() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty(ProductionSafetyValidator.ALLOW_DISABLED_IN_PROD, "true");
        environment.setActiveProfiles("prod");

        assertThatCode(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void localProfileDoesNotNeedTheOptInToDisableAuthentication() {
        assertThatCode(validator(new MockEnvironment(), disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsShortOperatorToken() {
        MarketGuardSecurityProperties security =
                new MarketGuardSecurityProperties(false, "", "", "too-short-token", List.of(), 120, 0);

        assertThatThrownBy(validator(new MockEnvironment(), security, disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 characters");
    }

    @Test
    void rejectsOperatorTokenWithControlCharacters() {
        MarketGuardSecurityProperties security = new MarketGuardSecurityProperties(
                false, "", "", "0123456789abcdef0123456789abcdef\n", List.of(), 120, 0);

        assertThatThrownBy(validator(new MockEnvironment(), security, disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("control characters");
    }

    @Test
    void acceptsLongOperatorToken() {
        MarketGuardSecurityProperties security = new MarketGuardSecurityProperties(
                false, "", "", "0123456789abcdef0123456789abcdef", List.of(), 120, 0);

        assertThatCode(validator(new MockEnvironment(), security, disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsH2ConsoleOnNonLoopbackAddress() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.h2.console.enabled", "true")
                .withProperty("server.address", "0.0.0.0");

        assertThatThrownBy(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("H2 console");
    }

    @Test
    void rejectsH2ConsoleWithoutExplicitBindAddress() {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.h2.console.enabled", "true");

        assertThatThrownBy(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("H2 console");
    }

    @Test
    void allowsH2ConsoleOnLoopbackOrWhenDisabled() {
        for (String address : List.of("127.0.0.1", "::1", "[::1]", "localhost")) {
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("spring.h2.console.enabled", "true")
                    .withProperty("server.address", address);
            assertThatCode(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                    .doesNotThrowAnyException();
        }
        MockEnvironment consoleOff = new MockEnvironment().withProperty("server.address", "0.0.0.0");
        assertThatCode(validator(consoleOff, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void treatsHostnamesOtherThanLocalhostAsNonLoopbackWithoutResolvingThem() {
        assertThat(ProductionSafetyValidator.isLoopback("marketguard.example")).isFalse();
        assertThat(ProductionSafetyValidator.isLoopback("192.168.0.10")).isFalse();
        assertThat(ProductionSafetyValidator.isLoopback("127.0.0.2")).isTrue();
        assertThat(ProductionSafetyValidator.isLoopback(" ")).isFalse();
    }

    @Test
    void rejectsWildcardOrigins() {
        MarketGuardSecurityProperties security =
                new MarketGuardSecurityProperties(true, "operator", "a-secure-password", "", List.of("*"), 120, 0);

        assertThatThrownBy(validator(new MockEnvironment(), security, disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Wildcard");
    }

    @Test
    void acceptsSecureProductionConfiguration() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        MarketGuardSecurityProperties security = new MarketGuardSecurityProperties(
                true, "operator", "a-secure-password", "", List.of("https://marketguard.example"), 120, 0);

        assertThatCode(validator(environment, security, disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    private static ProductionSafetyValidator validator(MockEnvironment environment,
                                                        MarketGuardSecurityProperties security,
                                                        CollectorProperties collector,
                                                        TossApiProperties toss) {
        return new ProductionSafetyValidator(environment, security, collector, toss);
    }

    private static MarketGuardSecurityProperties disabledSecurity() {
        return new MarketGuardSecurityProperties(false, "", "", "", List.of(), 120, 0);
    }

    private static CollectorProperties disabledCollector() {
        return new CollectorProperties(false, 30_000);
    }
}
