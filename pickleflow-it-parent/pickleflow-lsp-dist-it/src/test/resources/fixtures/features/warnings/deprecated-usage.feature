# extended: true
@LegacyTag
Feature: Deprecated Features

  Scenario: Legacy Purchase
    Given a legacy stocked item SKU-1
    When the customer buys SKU-1
    Then the order is confirmed
