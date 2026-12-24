Feature: Scenario outline

  Scenario Outline: Adding <a> and <b>
    Given <a> is added
    And <b> is added
    Then the sum is <sum>

    Examples: Sums
      | a | b | sum |
      | 1 | 2 | 3   |
      | 2 | 2 | 5   |
