Feature: Step arounds

  @counted-steps
  Scenario: A step around runs before each step, with the scenario's state
    Given 1 is added
    Then the sum is 3

  @step-around-fails
  Scenario: A failing step around fails its step, and the steps after it do not run
    Given a step that passes
    Then a step that passes

  Scenario: Step arounds run only in the scenarios their tags select
    Given 1 is added
    Then the sum is 1
