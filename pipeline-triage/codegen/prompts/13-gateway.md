---
id: 13
model: opus
title: api-gateway: routes, JWT, rate limit, correlation id
context: docs/05-security.md
verify: mvn -B -ntp -q -pl api-gateway -am test
---
Create module `api-gateway` (REACTIVE — WebFlux; do NOT reference triage-common), package `com.publicissapient.triage.gateway`:
1. `GatewayApplication`.
2. `application.yml` (port 8080) with routes under `spring.cloud.gateway.server.webflux.routes` (Spring Cloud 2025.0 property prefix) per the routing table in docs/05: ingestion `/api/v1/webhooks/**` → `${INGESTION_URL:http://localhost:8081}` with RequestRateLimiter (redis-rate-limiter replenishRate 50, burstCapacity 100, key-resolver `#{@principalKeyResolver}`) and CircuitBreaker `ingestionCB`; incidents → `${INCIDENT_URL:http://localhost:8082}` with Retry (GET, retries 2); diagnoses + known-fixes → `${DIAGNOSIS_URL:http://localhost:8083}`; remediations + remediation-policy → `${REMEDIATION_URL:http://localhost:8084}`. JWT issuer as CONTRACT. Actuator health/prometheus exposed.
3. `config.SecurityConfig` (`@EnableWebFluxSecurity`): `/actuator/health/**`, `/actuator/prometheus` permitAll; `/api/**` authenticated via oauth2ResourceServer jwt; CSRF off.
4. `config.KeyResolverConfig`: bean `principalKeyResolver` = authenticated principal name, else client IP.
5. `filter.CorrelationIdGlobalFilter implements GlobalFilter, Ordered` (highest precedence): adds `X-Correlation-Id` if missing (UUID), forwards it downstream and to the response; strips incoming `X-Internal-*` headers.
Tests: `CorrelationIdGlobalFilterTest` using `MockServerWebExchange` + a capturing `GatewayFilterChain` (id generated when absent, preserved when present, X-Internal-Secret removed). `GatewaySecurityTest` with `@SpringBootTest(webEnvironment=RANDOM_PORT, properties={...routes pointing to a WireMock server, spring.data.redis.repositories.enabled=false})` + `@MockitoBean ReactiveJwtDecoder` and `WebTestClient`: GET /api/v1/incidents without token → 401; with `mockJwt()` → proxied 200 from WireMock and the downstream request carried X-Correlation-Id. If Redis is required for the incidents route, ensure only the ingestion route uses the rate limiter.
LESSON L12 (mandatory): CORS for the API explorer. Allowed origins from `${CORS_ALLOWED_ORIGINS:http://localhost:8088,http://localhost:3000}`, methods GET/POST/PUT/DELETE/OPTIONS, headers Authorization, Content-Type, X-Correlation-Id, `allowCredentials=false`, max-age 3600; preflight (`OPTIONS`) must succeed WITHOUT a token. Add a WebTestClient test: preflight from `http://localhost:8088` returns 200 with `Access-Control-Allow-Origin`, and a disallowed origin gets no allow-origin header.
