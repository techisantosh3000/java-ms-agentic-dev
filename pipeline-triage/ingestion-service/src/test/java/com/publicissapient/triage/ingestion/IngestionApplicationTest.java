package com.publicissapient.triage.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.ingestion.service.IngestionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Verifies the production wiring; no connection to Kafka or Redis is opened at start-up. */
@SpringBootTest
@ActiveProfiles("test")
class IngestionApplicationTest {

    @Autowired
    private IngestionService ingestionService;

    @Test
    void contextStarts() {
        assertThat(ingestionService).isNotNull();
    }
}
