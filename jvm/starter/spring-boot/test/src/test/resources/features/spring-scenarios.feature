# language: en
Feature: Scenarios run as Spring tests of a @SpringScenarios class

  @orders
  Scenario: An item in stock is accepted
    Given "tea" is in stock
    When the customer orders "tea"
    Then the order is "accepted"
    And the stock was checked for "tea"

  @orders
  Scenario: The mock starts over in the next scenario
    When the customer orders "tea"
    Then the order is "rejected"
    And the stock was checked for "tea"
