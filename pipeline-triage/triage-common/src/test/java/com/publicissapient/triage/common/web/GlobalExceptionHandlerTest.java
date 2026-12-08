package com.publicissapient.triage.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.exception.ConflictException;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.exception.PayloadTooLargeException;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @BeforeEach
    void bindCorrelationId() {
        MDC.put("correlationId", "corr-1");
    }

    @AfterEach
    void clearCorrelationId() {
        MDC.remove("correlationId");
    }

    @Test
    void notFoundIs404() {
        assertProblem(handler.handleNotFound(new NotFoundException("missing")), 404, "not-found");
    }

    @Test
    void conflictIs409() {
        assertProblem(handler.handleConflict(new ConflictException("clash")), 409, "conflict");
    }

    @Test
    void illegalStateTransitionIs409() {
        var problem = handler.handleIllegalStateTransition(new IllegalStateTransitionException("no"));

        assertProblem(problem, 409, "illegal-state-transition");
    }

    @Test
    void accessDeniedIs403() {
        assertProblem(handler.handleAccessDenied(new AccessDeniedException("no")), 403, "access-denied");
    }

    @Test
    void payloadTooLargeIs413() {
        var problem = handler.handlePayloadTooLarge(new PayloadTooLargeException("too big"));

        assertProblem(problem, 413, "payload-too-large");
    }

    @Test
    void validationFailureIs400AndListsFieldErrors() throws NoSuchMethodException {
        var binding = new BeanPropertyBindingResult(new Object(), "request");
        binding.addError(new FieldError("request", "pipelineId", "must not be blank"));
        var parameter = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);

        var problem = handler.handleValidation(new MethodArgumentNotValidException(parameter, binding));

        assertProblem(problem, 400, "validation");
        assertThat(problem.getProperties()).containsEntry("errors",
                List.of(new GlobalExceptionHandler.FieldViolation("pipelineId", "must not be blank")));
    }

    @Test
    void unexpectedErrorIs500WithoutLeakingTheCause() {
        var response = handler.handleUnexpected(new IllegalStateException("db password wrong"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertProblem(response.getBody(), 500, "internal-error");
        assertThat(response.getBody().getDetail()).doesNotContain("password");
    }

    @Test
    void frameworkErrorsKeepTheirStatusAndHeaders() {
        var ex = new HttpRequestMethodNotSupportedException("DELETE", List.of(HttpMethod.GET.name()));

        var response = handler.handleUnexpected(ex);

        assertThat(response.getStatusCode().value()).isEqualTo(405);
        assertThat(response.getHeaders().getAllow()).containsExactly(HttpMethod.GET);
        assertProblem(response.getBody(), 405, "request-failed");
    }

    private static void assertProblem(ProblemDetail problem, int status, String name) {
        assertThat(problem.getStatus()).isEqualTo(status);
        assertThat(problem.getType()).isEqualTo(URI.create("urn:triage:problem:" + name));
        assertThat(problem.getProperties()).containsEntry("correlationId", "corr-1");
    }
}
