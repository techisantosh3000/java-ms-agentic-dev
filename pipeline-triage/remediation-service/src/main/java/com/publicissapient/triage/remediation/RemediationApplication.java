package com.publicissapient.triage.remediation;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Scans the whole platform package so that the shared beans of triage-common are picked up. */
@SpringBootApplication(scanBasePackages = "com.publicissapient.triage")
public class RemediationApplication {

    public static void main(String[] args) {
        SpringApplication.run(RemediationApplication.class, args);
    }
}
