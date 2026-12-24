Feature: Background

  Background:
    Given 1 is added

  Scenario: The background runs before the scenario's steps
    When 2 is added
    Then the sum is 3

  Scenario: Each scenario starts afresh, with the background only
    Then the sum is 1
