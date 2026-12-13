# extended: true
# language: en
Feature: Standalone Checkout

  @Retry(max = 2)
  Scenario: Apply configured discount and recover on retry
    Given the environment is "${shop.env}"
    And the scenario name is "#{#scenario.name}"
    When a flaky gateway succeeds on attempt 2
    Then the configured discount is ${shop.discount} percent
