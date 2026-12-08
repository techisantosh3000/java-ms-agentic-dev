# Traceability: S4, S6
Feature: Incident de-duplication and resolution

  @S4
  Scenario: A repeated failure with the same fingerprint rolls up into the open incident
    Given an OPEN incident with fingerprint F
    When another failure with fingerprint F arrives
    Then occurrenceCount increases by 1
    And no incident.opened.v1 is published

  @S6
  Scenario: An engineer resolves a diagnosed incident and saves a known fix
    Given a DIAGNOSED incident
    When POST /resolve with saveAsKnownFix=true
    Then status=RESOLVED and incident.resolved.v1 is published with saveAsKnownFix=true
    And resolving a RESOLVED incident returns 409
