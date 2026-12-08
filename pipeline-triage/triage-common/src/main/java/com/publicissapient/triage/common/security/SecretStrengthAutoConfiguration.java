package com.publicissapient.triage.common.security;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/** Runs {@link SecretStrengthValidator} before any application bean is created, so nothing uses a weak secret. */
@AutoConfiguration
public class SecretStrengthAutoConfiguration {

    @Bean
    static BeanFactoryPostProcessor secretStrengthCheck(Environment environment) {
        return beanFactory -> SecretStrengthValidator.validate(environment);
    }
}
