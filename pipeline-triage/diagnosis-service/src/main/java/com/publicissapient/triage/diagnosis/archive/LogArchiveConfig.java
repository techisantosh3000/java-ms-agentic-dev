package com.publicissapient.triage.diagnosis.archive;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(LogArchiveProperties.class)
class LogArchiveConfig {

    @Bean
    LogArchive logArchive(LogArchiveProperties settings, CircuitBreakerRegistry breakers, MeterRegistry meters) {
        return settings.usable()
                ? new ResilientLogArchive(new S3LogArchive(settings, Clock.systemUTC()),
                        breakers.circuitBreaker("logArchive"), meters)
                : new NoopLogArchive();
    }
}
