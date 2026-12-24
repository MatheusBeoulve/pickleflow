Feature: Rule

  Background:
    Given 1 is added

  Scenario: Outside the rule only the feature's background runs
    Then the sum is 1

  Rule: A rule's background runs after the feature's

    Background:
      Given 10 is added

    Scenario: Inside the rule both backgrounds run
      Then the sum is 11
