# language: en
Feature: Scenarios run as Micronaut tests of a @MicronautScenarios class

  @orders
  Scenario: An item in stock is accepted
    Given "tea" is in stock
    When the customer orders "tea"
    Then the order is "accepted"
    And the stock holds 1 of "tea"

  @orders
  Scenario: The mock starts over in the next scenario
    When the customer orders "tea"
    Then the order is "rejected"
    And the stock holds 0 of "tea"

  @default-micronaut-scenarios
  Scenario: A default MicronautScenarios class runs without an explicit MicronautTest annotation
    Then the default Micronaut context is injected
