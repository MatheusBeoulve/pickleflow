# extended: true
Feature: Broken Syntax

  @Smoke
  Background:
    Given the following catalog items:
      | sku   |
      | SKU-1 | extra |

  Scenario Outline: Step After Examples
    Given a stocked item <sku>

    Examples:
      | sku   |
      | SKU-1 |
    Then the order is confirmed

  Scenario: Unclosed DocString
    When the order payload is:
      """json
      {"unclosed": true}
