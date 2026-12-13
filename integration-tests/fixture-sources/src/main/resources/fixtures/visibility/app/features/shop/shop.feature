Feature: Shop

  Scenario: Glue reaching the shop package
    Given the shop opens
    And the shop charges 5 EUR
    And the common clock ticks
    And the library greets Ann
    And the card is charged
    And the library internals run
    Then the shop prints a receipt:
      """receipt
      total 5 EUR
      """
