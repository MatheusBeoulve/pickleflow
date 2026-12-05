@Retry(max=2)
Feature: Missing Extended Header

  Scenario: Plain Tag Fallback
    Given a stocked item SKU-1
    Then the order is confirmed
