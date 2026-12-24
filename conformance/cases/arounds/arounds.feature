Feature: Arounds

  @seeded
  Scenario: An around runs before the scenario's steps, with the scenario's state
    Then the sum is 10

  @around-fails
  Scenario: A failing around fails its scenario before its steps
    Then a step that passes

  Scenario: Arounds run only on the scenarios their tags select
    Then the sum is 0
