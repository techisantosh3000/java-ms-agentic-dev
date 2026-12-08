---
name: add-endpoint
description: Add or change a REST endpoint from the OpenAPI spec with DTOs, RBAC and tests. Use when implementing or modifying an API operation in any service.
---
# Add a REST endpoint

1. Find the operation in `api/openapi/<service>.yaml` (path, method, schemas, responses, role in the summary) and the role in `docs/05-security.md` (RBAC matrix).
2. DTOs: Java records in `<service>/.../web/`, Bean Validation matching the schema (`@NotBlank`, `@Size`, `@Min`...).
3. Controller method: `@PreAuthorize("hasRole('<ROLE>')")`, correct status (`201/202/200`), delegate to the service layer, no business logic in the controller. Errors come from the common `GlobalExceptionHandler` (ProblemDetail).
4. Test with `@WebMvcTest(<Controller>.class)` + `@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class})`, `@MockitoBean` for the service and `JwtDecoder`. Cover: 401 without token, 403 with a too-low role, success, 400 validation, 404/409 where the spec lists them. Use `jwt().authorities(new SimpleGrantedAuthority("ROLE_X"))`.
5. Run `mvn -B -ntp -q -pl <service> -am test`. If the spec changed, run `npx -y @redocly/cli@2 lint api/openapi/<service>.yaml --config redocly.yaml`.
