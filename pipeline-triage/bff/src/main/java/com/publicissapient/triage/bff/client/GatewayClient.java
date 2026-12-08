package com.publicissapient.triage.bff.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.publicissapient.triage.bff.config.BffProperties;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The only way out of the BFF: calls the API gateway with the token of the caller's session (token relay),
 * with a timeout per call and one circuit breaker per downstream service.
 */
@Component
public class GatewayClient {

    private final RestClient reads;
    private final RestClient writes;
    private final CircuitBreakerRegistry breakers;

    private final SessionAccessToken accessToken;

    public GatewayClient(RestClient.Builder builder, BffProperties properties, CircuitBreakerRegistry breakers,
            SessionAccessToken accessToken) {
        this.accessToken = accessToken;
        this.reads = client(builder, properties, properties.readTimeout());
        this.writes = client(builder, properties, properties.writeTimeout());
        this.breakers = breakers;
    }

    private static RestClient client(RestClient.Builder builder, BffProperties properties, Duration readTimeout) {
        var http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(readTimeout);
        return builder.clone().baseUrl(properties.gatewayUrl().toString()).requestFactory(factory).build();
    }

    /** Query values are encoded as URI variables; null values are left out. */
    public JsonNode get(String dependency, String path, Map<String, ?> query, Object... pathVariables) {
        var present = new LinkedHashMap<String, Object>();
        query.forEach((name, value) -> {
            if (value != null) {
                present.put(name, value);
            }
        });
        var token = accessToken.value();
        return call(dependency, () -> reads.get()
                .uri(uri -> {
                    uri.path(path);
                    var variables = new java.util.ArrayList<>(java.util.List.of(pathVariables));
                    present.forEach((name, value) -> {
                        uri.queryParam(name, "{" + name + "}");
                        variables.add(value);
                    });
                    return uri.build(variables.toArray());
                })
                .headers(headers -> relay(headers, token))
                .retrieve()
                .body(JsonNode.class));
    }

    public JsonNode post(String dependency, String path, Object body, Object... pathVariables) {
        var token = accessToken.value();
        return call(dependency, () -> {
            var request = writes.post().uri(path, pathVariables).headers(headers -> relay(headers, token));
            if (body != null) {
                request.body(body);
            }
            return request.retrieve().body(JsonNode.class);
        });
    }

    private static void relay(HttpHeaders headers, String token) {
        headers.setBearerAuth(token);
        headers.set("X-Correlation-Id", CorrelationIdFilter.current());
    }

    private JsonNode call(String dependency, Supplier<JsonNode> request) {
        try {
            return breakers.circuitBreaker(dependency, "downstream").executeSupplier(request);
        } catch (CallNotPermittedException e) {
            throw new DownstreamException(dependency, HttpStatus.SERVICE_UNAVAILABLE,
                    "The " + dependency + " service is temporarily unavailable", e);
        } catch (HttpClientErrorException e) {
            throw new DownstreamException(dependency, e.getStatusCode(), detailOf(dependency, e), e);
        } catch (ResourceAccessException e) {
            var timedOut = e.getCause() instanceof HttpTimeoutException;
            throw new DownstreamException(dependency,
                    timedOut ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY,
                    "The " + dependency + " service " + (timedOut ? "did not answer in time" : "cannot be reached"), e);
        } catch (RestClientException e) {
            throw new DownstreamException(dependency, HttpStatus.BAD_GATEWAY,
                    "The " + dependency + " service failed", e);
        }
    }

    /** Passes on the detail of a downstream problem body, never a raw body. */
    private static String detailOf(String dependency, HttpClientErrorException e) {
        try {
            var problem = e.getResponseBodyAs(ProblemDetail.class);
            if (problem != null && problem.getDetail() != null) {
                return problem.getDetail();
            }
        } catch (RuntimeException unreadable) {
            // Fall through to the generic message.
        }
        return "The " + dependency + " service refused the request";
    }
}
