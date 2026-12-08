package com.publicissapient.triage.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Backend-for-frontend. Of triage-common only the web package is scanned: the BFF has no Kafka, and it replaces the
 * stateless resource-server security of the services with a session-based login ({@code BffSecurityConfig}).
 */
@SpringBootApplication(scanBasePackages = {
        "com.publicissapient.triage.bff",
        "com.publicissapient.triage.common.web"})
@ConfigurationPropertiesScan
public class BffApplication {

    public static void main(String[] args) {
        SpringApplication.run(BffApplication.class, args);
    }
}
