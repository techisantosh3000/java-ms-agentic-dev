# Traceability: S10, S11
Feature: Automatic and approved remediation

  @S10
  Scenario Outline: A low-risk failure above the confidence threshold is retried automatically
    Given category=<category>, confidence=<confidence> and attempt 1
    Then an AUTO_RETRY action is executed via OrchestratorClient
    And remediation.executed.v1 has status=SUCCEEDED

    Examples:
      | category        | confidence |
      | TRANSIENT_INFRA | 0.80       |
      | TRANSIENT_INFRA | 0.85       |
      | TRANSIENT_INFRA | 1.00       |
      | UPSTREAM_DELAY  | 0.80       |
      | UPSTREAM_DELAY  | 0.95       |

  @S11
  Scenario Outline: An engineer approves a proposed remediation
    Given the orchestrator <answer> retries
    And category=SCHEMA_DRIFT
    Then the action is PENDING_APPROVAL and remediation.proposed.v1 is published
    When an ENGINEER approves
    Then status moves to EXECUTING then <result>
    And a VIEWER approving gets 403

    Examples:
      | answer  | result    |
      | accepts | SUCCEEDED |
      | refuses | FAILED    |

  @S11
  Scenario Outline: A viewer cannot approve a pending action
    Given category=<category>
    Then a VIEWER approving gets 403
    And the action is PENDING_APPROVAL and remediation.proposed.v1 is published

    Examples:
      | category            |
      | SCHEMA_DRIFT        |
      | DATA_QUALITY        |
      | CODE_DEFECT         |
      | AUTH_PERMISSION     |
      | UNKNOWN             |

  @S11
  Scenario Outline: An engineer rejects a proposed remediation
    Given category=<category>
    When an ENGINEER rejects
    Then the action is REJECTED and the orchestrator is not called

    Examples:
      | category        |
      | SCHEMA_DRIFT    |
      | DATA_QUALITY    |
      | CODE_DEFECT     |
      | AUTH_PERMISSION |
