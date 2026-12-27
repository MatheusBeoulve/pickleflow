# language: en
Feature: Scenarios run with the injector of a @GuiceScenarios class

  @orders
  Scenario: A stocked item is accepted into the scenario's basket
    When the customer orders "tea"
    Then the order is "accepted"
    And the basket holds 1 of what was ordered

  @orders
  Scenario: The next scenario starts with a basket of its own
    When the customer orders "coffee"
    Then the order is "rejected"
    And the basket holds 0 of what was ordered
