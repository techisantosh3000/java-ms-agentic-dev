---
id: 02
model: sonnet
title: triage-common: exceptions, correlation filter, problem handler, JWT security
context: triage-common/src/main/java/**/*.java, docs/05-security.md
verify: mvn -B -ntp -q -pl triage-common -am test
---
Create in `triage-common`:
1. `common.exception`: NotFoundException, ConflictException, IllegalStateTransitionException, PayloadTooLargeException.
2. `common.web.CorrelationIdFilter` and `common.web.GlobalExceptionHandler` exactly as in the CONTRACT (use `ProblemDetail.forStatusAndDetail`, set `type` to `urn:triage:problem:<kebab-name>`, property `correlationId` from `CorrelationIdFilter.current()`).
3. `common.security.JwtRoleConverter` and `common.security.SecurityConfig` exactly as in the CONTRACT. Use Spring Security 6.5 lambda DSL. Write 401/403 as ProblemDetail JSON via a custom `AuthenticationEntryPoint` and `AccessDeniedHandler` (`ObjectMapper` injected).
Tests:
- `CorrelationIdFilterTest` (MockHttpServletRequest/Response + MockFilterChain): generates an id when absent, echoes an incoming one, MDC cleared after the chain.
- `GlobalExceptionHandlerTest`: call handler methods directly; assert status codes 404/409/413/500 and the correlationId property.
- `JwtRoleConverterTest`: build `Jwt` with `Jwt.withTokenValue("t").header("alg","none").claim("realm_access", Map.of("roles", List.of("engineer"))).claim("preferred_username","alice").build()`; expect authority ROLE_ENGINEER and name alice; missing realm_access → no authorities.
