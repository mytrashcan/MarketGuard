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
    void productionAllowsExplicitlyDisabledAuthenticationBehindLoopbackPublishing() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("server.address", "0.0.0.0");
        environment.setProperty("marketguard.security.loopback-published", "true");

        assertThatCode(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void allowsDisabledAuthenticationOnLoopbackBind() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("server.address", "127.0.0.1");

        assertThatCode(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void refusesAnonymousReadsOnPublicBind() {
        for (String address : new String[] {"0.0.0.0", "192.168.0.10", "::"}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles("prod");
            environment.setProperty("server.address", address);

            assertThatThrownBy(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("MARKETGUARD_SECURITY_ENABLED=false");
        }
    }

    @Test
    void refusesAnonymousReadsWhenNoBindAddressIsSet() {
        assertThatThrownBy(validator(new MockEnvironment(), disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("all interfaces");
    }

    @Test
    void refusesH2ConsoleOnPublicBindEvenWithAuthentication() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("server.address", "0.0.0.0");
        environment.setProperty("spring.h2.console.enabled", "true");
        MarketGuardSecurityProperties security = new MarketGuardSecurityProperties(
                true, "operator", "a-secure-password", "", List.of("http://localhost:5050"), 120, 0);

        assertThatThrownBy(validator(environment, security, disabledCollector(), VALID_TOSS)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("H2 console");
    }

    @Test
    void allowsH2ConsoleOnLoopbackBind() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("server.address", "127.0.0.1");
        environment.setProperty("spring.h2.console.enabled", "true");

        assertThatCode(validator(environment, disabledSecurity(), disabledCollector(), VALID_TOSS)::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void recognisesLoopbackAddresses() {
        for (String address : new String[] {"127.0.0.1", "127.1.2.3", "localhost", "::1", "[::1]", "0:0:0:0:0:0:0:1"}) {
            assertThat(ProductionSafetyValidator.isLoopback(address)).as(address).isTrue();
        }
        for (String address : new String[] {"", "0.0.0.0", "::", "10.0.0.1", "127.0.0.256", "127.example.com"}) {
            assertThat(ProductionSafetyValidator.isLoopback(address)).as(address).isFalse();
        }
        assertThat(ProductionSafetyValidator.isLoopback(null)).isFalse();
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
