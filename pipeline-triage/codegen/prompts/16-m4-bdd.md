---
id: 16
model: sonnet
title: M4: BDD (Cucumber) scenarios traceable to stories
context: backlog/BACKLOG.md, incident-service/src/main/java/**/domain/*.java, incident-service/src/main/java/**/service/IncidentService.java, diagnosis-service/src/main/java/**/domain/**/*.java, remediation-service/src/main/java/**/domain/*.java
verify: mvn -B -ntp -q test
---
Add Cucumber BDD tests (no Docker; domain + services with Mockito/in-memory fakes) using JUnit Platform Suite:
- incident-service: `src/test/resources/features/incident_dedup.feature` (@S4, @S6) + step defs + `RunCucumberTest` (`@Suite @IncludeEngines("cucumber") @SelectClasspathResource("features") @ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.publicissapient.triage.incident.bdd")`, plugin `pretty, html:target/cucumber-report.html, json:target/cucumber.json`).
- diagnosis-service: `diagnosis_chain.feature` (@S7 @S8 @S9) using Scenario Outline with an Examples table of error messages → expected category/source.
- remediation-service: `auto_remediation.feature` (@S10 @S11).
Use the exact Gherkin acceptance criteria from BACKLOG.md as the basis; every feature file starts with a comment `# Traceability: S<n>`. Use plain Java step definitions with in-memory fake repositories (no Spring context) so they run fast.
