---
id: 07
model: opus
title: incident-service: REST API with RBAC
context: api/openapi/incident-service.yaml, incident-service/src/main/java/**/*.java, triage-common/src/main/java/**/security/*.java, triage-common/src/main/java/**/web/*.java
verify: mvn -B -ntp -q -pl incident-service -am test
---
Create in `incident-service` package `web`, implementing the OpenAPI spec exactly:
1. DTO records: IncidentResponse, OccurrenceResponse, IncidentDetailResponse, IncidentPageResponse, ResolveRequest (@NotBlank @Size(min=3,max=2000) resolution, boolean saveAsKnownFix, RootCauseCategory confirmedCategory), DismissRequest; a `IncidentMapper` (static methods).
2. `IncidentController` at `/api/v1/incidents`: list (VIEWER, `size` max 100 → clamp, sort openedAt desc), get (VIEWER), resolve (ENGINEER), dismiss (ADMIN). Current username from `Authentication#getName()`.
Tests: `IncidentControllerTest` with `@WebMvcTest(IncidentController.class)`, `@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class})`, `@MockitoBean IncidentService`, `@MockitoBean JwtDecoder`:
401 without token; VIEWER can GET list; VIEWER POST resolve → 403; ENGINEER resolve → 200; ADMIN can resolve (hierarchy); ENGINEER dismiss → 403; NotFoundException → 404 problem+json; IllegalStateTransitionException → 409; blank resolution → 400 with errors[].
Use `SecurityMockMvcRequestPostProcessors.jwt().authorities(...)`. Note: in a @WebMvcTest the RoleHierarchy bean from SecurityConfig applies to @PreAuthorize.
