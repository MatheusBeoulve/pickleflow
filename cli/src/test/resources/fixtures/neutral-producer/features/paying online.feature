# extended: true
Feature: Paying online

  @web
  Scenario: In the browser
    When the shopper pays
    Then the cart is checked

  @Retry(max = 3, mode = SLOW)
  Scenario: Elsewhere
    When the shopper pays
