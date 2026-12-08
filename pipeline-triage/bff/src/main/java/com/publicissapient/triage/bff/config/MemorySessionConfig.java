package com.publicissapient.triage.bff.config;

import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession;

/** In-memory sessions for tests and single-instance runs without Redis ({@code bff.session-store=memory}). */
@Configuration
@ConditionalOnProperty(name = "bff.session-store", havingValue = "memory")
@EnableSpringHttpSession
public class MemorySessionConfig {

    @Bean
    MapSessionRepository sessionRepository() {
        return new MapSessionRepository(new ConcurrentHashMap<>());
    }
}
