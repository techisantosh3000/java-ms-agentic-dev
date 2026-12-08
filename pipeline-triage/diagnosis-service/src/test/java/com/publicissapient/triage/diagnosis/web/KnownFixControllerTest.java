package com.publicissapient.triage.diagnosis.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import com.publicissapient.triage.diagnosis.service.KnownFixService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(KnownFixController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class KnownFixControllerTest {

    private static final String BASE = "/api/v1/known-fixes";
    private static final String FINGERPRINT = "e".repeat(64);
    private static final String BODY = """
            {"category":"SCHEMA_DRIFT","fix":"Refresh the schema"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KnownFixService knownFixService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void requestWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(knownFixService);
    }

    @Test
    void viewerCanListKnownFixes() throws Exception {
        when(knownFixService.list(null)).thenReturn(List.of(knownFix()));

        mvc.perform(get(BASE).with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fingerprint").value(FINGERPRINT))
                .andExpect(jsonPath("$[0].category").value("SCHEMA_DRIFT"))
                .andExpect(jsonPath("$[0].fix").value("Refresh the schema"))
                .andExpect(jsonPath("$[0].timesApplied").value(0));
    }

    @Test
    void listCanBeFilteredByCategory() throws Exception {
        mvc.perform(get(BASE).param("category", "CODE_DEFECT").with(withRole("VIEWER")))
                .andExpect(status().isOk());

        verify(knownFixService).list(RootCauseCategory.CODE_DEFECT);
    }

    @Test
    void unknownCategoryFilterIsBadRequest() throws Exception {
        mvc.perform(get(BASE).param("category", "NOPE").with(withRole("VIEWER")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(knownFixService);
    }

    @Test
    void engineerCannotSaveAKnownFix() throws Exception {
        mvc.perform(save(FINGERPRINT, BODY).with(withRole("ENGINEER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(knownFixService);
    }

    @Test
    void adminCanSaveAKnownFix() throws Exception {
        when(knownFixService.upsert(FINGERPRINT, RootCauseCategory.SCHEMA_DRIFT, "Refresh the schema"))
                .thenReturn(knownFix());

        mvc.perform(save(FINGERPRINT, BODY).with(withRole("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fingerprint").value(FINGERPRINT))
                .andExpect(jsonPath("$.fix").value("Refresh the schema"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "abc",
        "EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE",
        "gggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggg",
        "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    })
    void invalidFingerprintIsBadRequest(String fingerprint) throws Exception {
        mvc.perform(save(fingerprint, BODY).with(withRole("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        verifyNoInteractions(knownFixService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"fix\":\"Refresh the schema\"}",
        "{\"category\":\"SCHEMA_DRIFT\"}",
        "{\"category\":\"SCHEMA_DRIFT\",\"fix\":\"no\"}",
        "{\"category\":\"NOPE\",\"fix\":\"Refresh the schema\"}",
        "not json"
    })
    void invalidBodyIsBadRequest(String body) throws Exception {
        mvc.perform(save(FINGERPRINT, body).with(withRole("ADMIN")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(knownFixService);
    }

    private static MockHttpServletRequestBuilder save(String fingerprint, String body) {
        return put(BASE + "/" + fingerprint).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static KnownFix knownFix() {
        return new KnownFix(FINGERPRINT, RootCauseCategory.SCHEMA_DRIFT, "Refresh the schema");
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt().jwt(t -> t.claim("tenant_id", "default")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
