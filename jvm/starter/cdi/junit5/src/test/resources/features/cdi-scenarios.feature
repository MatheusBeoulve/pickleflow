# language: en
Feature: Scenarios run in CDI containers a @CdiScenarios class describes

  @orders
  Scenario: An item in stock is accepted
    Given "tea" is in stock
    When the customer orders "tea"
    Then the order is "accepted"
    And the stock holds 1 of "tea"

  @orders
  Scenario: The next scenario starts with a container of its own
    When the customer orders "tea"
    Then the order is "rejected"
    And the stock holds 0 of "tea"
