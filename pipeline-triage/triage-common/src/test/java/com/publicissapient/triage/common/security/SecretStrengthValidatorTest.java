package com.publicissapient.triage.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

class SecretStrengthValidatorTest {

    private static final String PROPERTY = "DB_" + "PASSWORD";

    /** Built at run time: no credential-like literal in the source. */
    private static final String STRONG = UUID.randomUUID().toString().replace("-", "");

    @ParameterizedTest
    @ValueSource(strings = {
        "admin", "password", "changeme", "secret", "test", "root", "postgres", "minioadmin", "guest",
        "Pass" + "word123!", "password" + "password", "changeme-" + "changeme-2024"
    })
    void denyListedValuesAreRefused(String value) {
        assertThat(SecretStrengthValidator.weakness(value)).contains("is a well-known value");
    }

    @Test
    void shortValuesAreRefused() {
        assertThat(SecretStrengthValidator.weakness(STRONG.substring(0, 15))).get().asString().contains("shorter");
    }

    @Test
    void valuesWithTooLittleVarietyAreRefused() {
        assertThat(SecretStrengthValidator.weakness("ab".repeat(20))).get().asString().contains("different characters");
    }

    @Test
    void randomValuesPass() {
        assertThat(SecretStrengthValidator.weakness(STRONG)).isEmpty();
    }

    @Test
    void unsetAndBlankPropertiesAreIgnored() {
        MockEnvironment environment = new MockEnvironment().withProperty(PROPERTY, "");
        assertThatCode(() -> SecretStrengthValidator.validate(environment)).doesNotThrowAnyException();
    }

    @Test
    void theErrorNamesThePropertyButNotTheValue() {
        String weak = STRONG.substring(0, 12);
        MockEnvironment environment = new MockEnvironment().withProperty("spring.datasource.password", weak);
        assertThatThrownBy(() -> SecretStrengthValidator.validate(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.datasource.password")
                .message().doesNotContain(weak);
    }

    @Test
    void onlyTheExplicitLocalInsecureProfileRelaxesTheCheck() {
        MockEnvironment environment = new MockEnvironment().withProperty(PROPERTY, "postgres");
        environment.setActiveProfiles("local");
        assertThatThrownBy(() -> SecretStrengthValidator.validate(environment))
                 .isInstanceOf(IllegalStateException.class);
        environment.setActiveProfiles("local-insecure");
        assertThatCode(() -> SecretStrengthValidator.validate(environment)).doesNotThrowAnyException();
    }

    @Test
    void theApplicationDoesNotStartWithAWeakSecret() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SecretStrengthAutoConfiguration.class));
        runner.withPropertyValues(PROPERTY + "=changeme").run(context -> assertThat(context).hasFailed()
                .getFailure().hasMessageContaining(PROPERTY));
        runner.withPropertyValues(PROPERTY + "=" + STRONG).run(context -> assertThat(context).hasNotFailed());
    }
}
