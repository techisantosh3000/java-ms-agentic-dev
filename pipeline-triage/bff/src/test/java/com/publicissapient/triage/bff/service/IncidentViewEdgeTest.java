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
import com.publicissapient.triage.bff.TestData;
import com.publicissapient.triage.bff.client.DownstreamException;
import com.publicissapient.triage.bff.client.GatewayClient;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IncidentViewEdgeTest {

    private final ObjectMapper json = new ObjectMapper();
    private final GatewayClient gateway = mock(GatewayClient.class);
    private final IncidentViewService service = new IncidentViewService(gateway, json);

    private void remediationsFailWith(int status) {
        when(gateway.get(anyString(), anyString(), anyMap(), any(Object[].class)))
                .thenReturn(json.createObjectNode());
        when(gateway.get(eq("remediations"), anyString(), anyMap(), any(Object[].class)))
                .thenThrow(TestData.failure("remediations", status));
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503, 504})
    void anOverloadedOrBrokenPartDegradesTheView(int status) {
        remediationsFailWith(status);

        assertThat(service.view(UUID.randomUUID()).unavailable()).containsExactly("remediations");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 409})
    void aClientErrorIsPassedOn(int status) {
        remediationsFailWith(status);

        assertThatThrownBy(() -> service.view(UUID.randomUUID())).isInstanceOf(DownstreamException.class);
    }
}
