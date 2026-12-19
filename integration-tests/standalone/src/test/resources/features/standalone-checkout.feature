# extended: true
# language: en
Feature: Standalone Checkout

  @Retry(max = 2)
  Scenario: Apply configured discount and recover on retry
    Given the environment is "standalone"
    And the scenario name is "Apply configured discount and recover on retry"
    When a flaky gateway succeeds on attempt 2
    Then the configured discount is 15 percent
