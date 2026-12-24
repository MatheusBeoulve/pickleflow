Feature: Failing step

  Scenario: A step fails and the steps after it do not run
    Given a step that passes
    When a step that fails with "boom"
    Then a step that passes
