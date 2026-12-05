Feature: Outline Row Validation

  Scenario Outline: Row Validation
    Then balance equals <units>.<cents>

    Examples:
      | units | cents |
      | 12    | 50    |
      | abc   | 50    |
