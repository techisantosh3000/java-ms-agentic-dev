package com.publicissapient.triage.diagnosis.archive;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code triage.log-archive.*}; every value comes from the environment (see application.yml). */
@ConfigurationProperties("triage.log-archive")
public record LogArchiveProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String endpoint,
        String publicEndpoint,
        @DefaultValue("triage-failure-logs") String bucket,
        @DefaultValue("us-east-1") String region,
        String accessKey,
        String secretKey,
        @DefaultValue("5m") Duration urlTtl) {

    public LogArchiveProperties {
        if (endpoint == null || endpoint.isBlank()) {
            // No endpoint override: real AWS S3. A public address left over from an emulator is ignored.
            endpoint = "https://s3." + region + ".amazonaws.com";
            publicEndpoint = endpoint;
        } else if (publicEndpoint == null || publicEndpoint.isBlank()) {
            publicEndpoint = endpoint;
        }
    }

    boolean usable() {
        return enabled && accessKey != null && !accessKey.isBlank() && secretKey != null && !secretKey.isBlank();
    }

    @Override
    public String toString() {
        return "LogArchiveProperties[enabled=" + enabled + ", endpoint=" + endpoint + ", bucket=" + bucket + "]";
    }
}
