# extended: true
@Smoke
Feature: Extended Shop

  @Retry(max = 3, mode = FULL)
  Scenario: Verified Retry
    Given a stocked item SKU-10
    When the customer buys SKU-10
    Then the order is confirmed

  Scenario Outline: Extended Outline
    Given a stocked item <sku>
    Then the receipt includes <sku>

    Examples:
      | sku    |
      | SKU-20 |
