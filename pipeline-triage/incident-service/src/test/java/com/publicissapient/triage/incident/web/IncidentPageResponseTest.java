package com.publicissapient.triage.incident.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class IncidentPageResponseTest {

    @Test
    void keepsItsOwnCopyOfTheContent() {
        var source = new ArrayList<IncidentResponse>();
        var page = new IncidentPageResponse(source, 0, 20, 0);

        source.add(null);

        assertThat(page.content()).isEqualTo(List.of());
    }
}
