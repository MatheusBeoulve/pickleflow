Feature: Other

  Scenario: Package glue of another package
    Given the common clock ticks
    And the shop opens
    And the shop charges 5 EUR
    Then the shop prints a receipt:
      """receipt
      total 5 EUR
      """
