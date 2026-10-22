# extended: true
Feature: Storefront Checkout

  Background:
    Given the storefront catalog is initialized

  @Browser("chrome")
  @Retry(maxAttempts = 2)
  Scenario: Express cart checkout
    When the shopper opens the checkout page
    And a cart worth 25 named "VIP"
    Then the cart total in cents is 2500

  @Browser("chrome")
  Scenario: Promo code checkout
    When the shopper opens the checkout page
    And a cart worth 10 named "PROMO"
    Then the cart total in cents is 1000

  @Browser("chrome")
  Scenario: Gift card checkout
    When the shopper opens the checkout page
    And a cart worth 15 named "GIFT"
    Then the cart total in cents is 1500

  @Browser("chrome")
  Scenario: Guest checkout with payload
    When the shopper opens the checkout page
    And the order items are submitted:
      | sku   | qty |
      | BK-01 | 2   |
    Then the confirmation payload is:
      """json
      {"status":"CONFIRMED"}
      """

  @ResourceLock("inventory")
  Scenario: Reserve primary warehouse stock
    When stock is reserved for "SKU-100"
    Then the reservation count is valid

  @ResourceLock("inventory")
  Scenario: Release and re-reserve warehouse stock
    When stock is reserved for "SKU-200"
    Then the reservation count is valid

  Scenario Outline: Calculate bulk discount
    When a cart worth <amount> named "<tier>"
    Then the cart total in cents is <expectedCents>

    Examples:
      | amount | tier     | expectedCents |
      | 5      | STANDARD | 500           |
      | 12     | GOLD     | 1200          |
