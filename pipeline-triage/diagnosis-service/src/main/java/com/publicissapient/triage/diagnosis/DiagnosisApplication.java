package com.publicissapient.triage.diagnosis;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Diagnosis service: finds the root cause of incidents. Scans the root package to pick up the common beans. */
@SpringBootApplication(scanBasePackages = "com.publicissapient.triage")
public class DiagnosisApplication {

    public static void main(String[] args) {
        SpringApplication.run(DiagnosisApplication.class, args);
    }
}
