# extended: true
@Owner(
  team = "core\u002dops",
  contact = { email = "ops@shop.test", primary = true },
  budget = 12.5,
  active = true
)
Feature: Nested Meta Tags And Composed Steps

  Scenario: Composed Repeated And Regex Steps
    Given a configured tenant acme
    And audit log records "tenant initialized"
    When price is 19.99 for USD
    And cost is 5.50 for EUR
    And audit log records "priced"
    Then balance equals 42.50
    And audit log records "verified"
