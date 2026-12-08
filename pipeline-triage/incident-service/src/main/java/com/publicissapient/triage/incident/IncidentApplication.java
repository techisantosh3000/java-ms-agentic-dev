package com.publicissapient.triage.incident;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Incident service: owns the incident lifecycle. Scans the root package to pick up the common beans. */
@SpringBootApplication(scanBasePackages = "com.publicissapient.triage")
public class IncidentApplication {

    public static void main(String[] args) {
        SpringApplication.run(IncidentApplication.class, args);
    }
}
