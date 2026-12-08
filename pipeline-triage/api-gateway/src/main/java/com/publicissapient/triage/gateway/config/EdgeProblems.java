package com.publicissapient.triage.gateway.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.unit.DataSize;
import org.springframework.web.ErrorResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

/** Errors raised at the edge are answered as problem+json, without exception names or stack traces. */
@Configuration
public class EdgeProblems {

    private static final Logger LOG = LoggerFactory.getLogger(EdgeProblems.class);

    @Bean
    @Order(-2)
    ErrorWebExceptionHandler problemErrorHandler(ObjectMapper json) {
        return (exchange, failure) -> {
            if (exchange.getResponse().isCommitted()) {
                return Mono.error(failure);
            }
            HttpStatusCode status = failure instanceof ErrorResponse error
                    ? error.getStatusCode() : HttpStatus.INTERNAL_SERVER_ERROR;
            if (status.is5xxServerError()) {
                LOG.error("Request failed at the gateway", failure);
            }
            return write(json, exchange, status);
        };
    }

    /** Runs after security; the route filter RequestSize would answer 413 without a body. */
    @Bean
    @Order(0)
    WebFilter bodyLimit(ObjectMapper json, @Value("${triage.gateway.max-request-size:256KB}") DataSize limit) {
        return (exchange, chain) -> exchange.getRequest().getHeaders().getContentLength() > limit.toBytes()
                ? write(json, exchange, HttpStatus.PAYLOAD_TOO_LARGE)
                : chain.filter(exchange);
    }

    private static Mono<Void> write(ObjectMapper json, ServerWebExchange exchange, HttpStatusCode status) {
        var known = HttpStatus.resolve(status.value());
        var problem = new LinkedHashMap<String, Object>();
        problem.put("type", "urn:triage:problem:request-failed");
        problem.put("title", known != null ? known.getReasonPhrase() : "Error");
        problem.put("status", status.value());
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        try {
            return response.writeWith(Mono.just(response.bufferFactory().wrap(json.writeValueAsBytes(problem))));
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
    }
}
