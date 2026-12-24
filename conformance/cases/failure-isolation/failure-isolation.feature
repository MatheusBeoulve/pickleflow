Feature: Failure isolation

  Scenario: The first scenario fails
    Given a step that fails with "first broke"

  Scenario: The second scenario still runs
    Given a step that passes
