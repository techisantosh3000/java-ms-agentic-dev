package com.publicissapient.triage.bff.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.bff.client.DownstreamException;
import com.publicissapient.triage.bff.client.GatewayClient;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class IncidentViewServiceTest {

    private final ObjectMapper json = new ObjectMapper();
    private final GatewayClient gateway = mock(GatewayClient.class);
    private final IncidentViewService service = new IncidentViewService(gateway, json);

    private void diagnosisFailsWith(HttpStatus status) {
        when(gateway.get(anyString(), anyString(), anyMap(), any(Object[].class)))
                .thenReturn(json.createObjectNode());
        when(gateway.get(eq("diagnoses"), anyString(), anyMap(), any(Object[].class)))
                .thenThrow(new DownstreamException("diagnoses", status, "failed", null));
    }

    @Test
    void anUnavailablePartIsReportedNotThrown() {
        diagnosisFailsWith(HttpStatus.GATEWAY_TIMEOUT);

        var view = service.view(UUID.randomUUID());

        assertThat(view.degraded()).isTrue();
        assertThat(view.unavailable()).containsExactly("diagnosis");
        assertThat(view.diagnosis()).isNull();
    }

    @Test
    void aRefusedPartIsNotHiddenAsDegradation() {
        diagnosisFailsWith(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> service.view(UUID.randomUUID())).isInstanceOf(DownstreamException.class);
    }
}
