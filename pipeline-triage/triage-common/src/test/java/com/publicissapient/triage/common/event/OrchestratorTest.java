package com.publicissapient.triage.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class OrchestratorTest {

    @Test
    void fromPathIgnoresCase() {
        assertThat(Orchestrator.fromPath("AirFlow")).isEqualTo(Orchestrator.AIRFLOW);
    }

    @Test
    void unknownOrchestratorThrows() {
        assertThatThrownBy(() -> Orchestrator.fromPath("oozie")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingOrchestratorThrows() {
        assertThatThrownBy(() -> Orchestrator.fromPath(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void valueIsLowercase() {
        assertThat(Orchestrator.DATABRICKS.value()).isEqualTo("databricks");
    }
}
