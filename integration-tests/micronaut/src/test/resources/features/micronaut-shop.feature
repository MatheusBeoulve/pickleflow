# extended: true
# language: en
Feature: Micronaut Shop

  Scenario: Compute total with live Micronaut service and application properties
    Given the store currency is "USD"
    When the customer checks out an item priced at 100
    Then the taxed total is "110"
    And the scenario cart state stays isolated

  Scenario: Second scenario receives a fresh scenario-scoped cart
    Given the store currency is "USD"
    When the customer checks out an item priced at 200
    Then the taxed total is "220"
    And the scenario cart state stays isolated
