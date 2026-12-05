# extended: true
@Issue('SINGLE-1')
Feature: Café ☕ Checkout — 日本語

  Scenario: Preço e Pedido
    Given a customer note "Café ☕ Preço 日本語"
    When the customer buys SKU-1
    Then the order is confirmed

  Scenario Outline: Catálogo — <sku>
    Given the following catalog items:
      | sku   |
      | <sku> |
    Then the receipt includes <sku>

    Examples:
      | sku   |
      | SKU-9 |
