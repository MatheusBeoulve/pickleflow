# extended: true
Feature: Retry

  @Retry(attempts = 3)
  Scenario: A scenario that fails twice passes on its third attempt
    Given a step that fails the first 2 times for "third time lucky"

  @Retry(attempts = 2)
  Scenario: A scenario that runs out of attempts fails with its last failure
    Given a step that fails the first 5 times for "never"

  Scenario: Without the tag a scenario runs once
    Given a step that fails the first 1 times for "once"
