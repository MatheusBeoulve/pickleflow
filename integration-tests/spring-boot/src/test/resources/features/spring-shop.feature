# extended: true
# language: en
Feature: Spring Boot Shop

  Scenario: Compute total with live Spring service and application properties
    Given the store currency is "#{#config.string('shop.currency')}"
    When the customer checks out an item priced at 100
    Then the taxed total is "#{@pricingService.totalWithTax(100)}"
    And the scenario cart total from SpEL is #{@cartState.lastTotal()}
    And the scenario cart state stays isolated

  Scenario: Second scenario receives a fresh scenario-scoped cart
    Given the store currency is "${shop.currency}"
    When the customer checks out an item priced at 200
    Then the taxed total is "#{@pricingService.totalWithTax(200)}"
    And the scenario cart total from SpEL is #{@cartState.lastTotal()}
    And the scenario cart state stays isolated
