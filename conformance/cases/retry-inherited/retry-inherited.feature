# extended: true
@Retry(attempts = 2)
Feature: Retry inherited

  Scenario: A scenario takes the feature's retry
    Given a step that fails the first 1 times for "inherited"

  Rule: A rule's scenarios take it too

    Scenario: A scenario in a rule takes the feature's retry
      Given a step that fails the first 1 times for "inherited in a rule"
