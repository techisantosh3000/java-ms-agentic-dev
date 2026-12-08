package com.publicissapient.triage.ingestion.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.ingestion.TestData;
import com.publicissapient.triage.ingestion.service.IngestionService;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Hostile or broken input at the public webhook: always a problem+json 4xx, never a stack trace. */
@WebMvcTest(WebhookController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class,
        IngestionExceptionHandler.class})
@ActiveProfiles("test")
class PublicEdgeTest {

    private static final String URL = "/api/v1/webhooks/airflow";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @MockitoBean
    private IngestionService ingestionService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "not json", "[]", "\"text\"", "{\"failedAt\":\"yesterday\"}",
            "{\"attributes\":42}"})
    void malformedJsonIsABadRequest(String body) throws Exception {
        assertProblem(post(URL).contentType(MediaType.APPLICATION_JSON).content(body), 400);
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("pipelineId", null), Arguments.of("pipelineId", ""),
                Arguments.of("pipelineId", "p".repeat(201)), Arguments.of("taskId", " "),
                Arguments.of("runId", "r".repeat(251)), Arguments.of("failedAt", null),
                Arguments.of("errorMessage", null), Arguments.of("errorMessage", "e".repeat(65537)),
                Arguments.of("attempt", 0), Arguments.of("attempt", -1));
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    void invalidFieldsAreRejected(String field, Object value) throws Exception {
        var body = json.writeValueAsString(TestData.webhook().with(field, value).fields());

        assertProblem(post(URL).contentType(MediaType.APPLICATION_JSON).content(body), 400);
    }

    @Test
    void missingContentTypeIsUnsupported() throws Exception {
        assertProblem(post(URL).content("{}"), 415);
    }

    @Test
    void wrongContentTypeIsUnsupported() throws Exception {
        assertProblem(post(URL).contentType(MediaType.TEXT_PLAIN).content("{}"), 415);
    }

    @Test
    void wrongMethodIsNotAllowed() throws Exception {
        assertProblem(get(URL), 405);
    }

    @Test
    void unknownPathIsNotFound() throws Exception {
        assertProblem(get("/api/v1/does-not-exist"), 404);
    }

    @Test
    void duplicatedAndUnexpectedHeadersChangeNothingAboutValidation() throws Exception {
        assertProblem(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}")
                .header("X-Correlation-Id", "one", "two").header("X-Unexpected", "a", "b"), 400);
    }

    private void assertProblem(MockHttpServletRequestBuilder request, int status) throws Exception {
        var response = mvc.perform(request.with(jwt().jwt(token -> token.claim("tenant_id", "default"))
                        .authorities(new SimpleGrantedAuthority("ROLE_INGESTOR"))))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(response.getContentAsString()).doesNotContain("Exception", "at com.", "at org.", "stackTrace");
        verifyNoInteractions(ingestionService);
    }
}
