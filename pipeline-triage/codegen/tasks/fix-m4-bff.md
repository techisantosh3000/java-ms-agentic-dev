Goal: make the M4 gate row "Security test in every service" pass for the `bff` module. Edit existing files in place; create only if missing. Never read or print `.env`. No git push. Do not touch scripts/evidence.ps1 (the user fixes it).

Add `bff/src/test/java/**/BffSecurityTest.java` (file name must match `*Security*Test.java`) following the pattern of the other services' security tests (look at one, for example the api-gateway or incident-service security test, and reuse its style). It must assert:
1. `GET /actuator/health` (and liveness/readiness if exposed) is reachable WITHOUT a session -> 200.
2. `GET /actuator/prometheus` is reachable without a session -> 200 (or whatever the other services expose for Prometheus scraping; keep consistent with them and with prometheus.yml).
3. Every other path under `/bff/**` without a session -> 401 (or the redirect to login if that is the real behaviour, then assert that explicitly).
4. A state-changing request (POST/PUT/DELETE) with a session but without a CSRF token -> 403.
5. No response body, header or Set-Cookie value contains a JWT-shaped string (`eyJ` followed by two dots) or the word `Bearer` followed by a token.
Do not weaken any existing security config to make a test pass; if a test fails because the behaviour differs, fix the test expectation to the real, documented behaviour and say so.
Verify: `mvn -B -ntp -q -pl bff -am test`. Print what was added and the test count.
