Feature: Undefined step

  Scenario: A step no glue defines runs as pending
    Given a step that passes
    When a step that no glue defines
    Then a step that passes
