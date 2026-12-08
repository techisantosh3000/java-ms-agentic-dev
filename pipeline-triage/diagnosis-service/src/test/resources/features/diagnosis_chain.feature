# Traceability: S7, S8, S9
Feature: Root-cause diagnosis chain (known fix, rules, LLM, fallback)

  @S7
  Scenario: An incident gets a category, confidence and suggested fix from the rules
    Given incident.opened.v1 with 'cannot resolve discount_pct given input columns'
    Then incident.diagnosed.v1 has category=SCHEMA_DRIFT, source=RULE, confidence>=0.9
    And incident.diagnosed.v1 has a suggested fix

  @S7 @S8
  Scenario Outline: Each error message is categorised by the expected source
    Given incident.opened.v1 with '<errorMessage>'
    Then source=<source> and category=<category>
    And incident.diagnosed.v1 has a suggested fix

    Examples:
      | errorMessage                                             | category            | source |
      | column order_total does not exist                        | SCHEMA_DRIFT        | RULE   |
      | duplicate key value violates unique constraint pk_orders | DATA_QUALITY        | RULE   |
      | Sensor wait_for_orders timed out                         | UPSTREAM_DELAY      | RULE   |
      | Connection reset by peer while writing to the warehouse  | TRANSIENT_INFRA     | RULE   |
      | java.lang.OutOfMemoryError: Java heap space              | RESOURCE_EXHAUSTION | RULE   |
      | Access Denied on bucket curated-zone                     | AUTH_PERMISSION     | RULE   |
      | KeyError: 'customer_id'                                  | CODE_DEFECT         | RULE   |
      | revenue check found 40% null amounts                     | DATA_QUALITY        | LLM    |
      | job ended with an unexplained exit status                | UNKNOWN             | LLM    |

  @S8
  Scenario: The LLM classifies an error that no rule matches
    Given an error matching no rule and the stub LLM returns DATA_QUALITY 0.7
    Then source=LLM and category=DATA_QUALITY
    And invalid LLM JSON falls back to UNKNOWN with confidence 0

  @S9
  Scenario: A confirmed fix is reused for a recurring fingerprint without calling the LLM
    Given incident.resolved.v1 with saveAsKnownFix=true for fingerprint F
    When a new incident with F opens
    Then source=KNOWN_FIX and the LLM is not called
