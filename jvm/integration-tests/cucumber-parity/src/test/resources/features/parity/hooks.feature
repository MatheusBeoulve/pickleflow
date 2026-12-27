@hooked
Feature: Hooks

  Scenario: Hooks run around a tagged scenario
    Given a till with 1 coins
    Then the till has 1 coins

  @logged
  Scenario: Hooks attach and log
    Given a till with 2 coins

  @stepped
  Scenario: Hooks run around each step
    Given a till with 3 coins
    And 1 coins are added
    Then 2 steps ran before this one

  @before-fails
  Scenario: A failing before hook skips the steps
    Given a till with 1 coins

  @after-fails
  Scenario: A failing after hook fails a scenario whose steps passed
    Given a till with 1 coins
