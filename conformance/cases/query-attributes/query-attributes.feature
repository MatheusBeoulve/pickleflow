# extended: true
Feature: Query by tag attributes

  @Retry(attempts = 1)
  Scenario: One attempt
    Given a step that passes

  @Retry(attempts = 3)
  Scenario: Three attempts
    Given a step that passes

  Scenario: No retry
    Given a step that passes
