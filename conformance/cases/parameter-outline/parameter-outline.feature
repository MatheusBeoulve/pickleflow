Feature: Placeholders in outlines

  Scenario Outline: A step expression's placeholders match outline parameters, row <n>
    Given the word <w> is kept
    And <n> is added
    Then the text is "<w>"
    And the sum is <n>

    Examples:
      | n  | w   |
      | 1  | one |
      | -2 | two |

  Scenario Outline: A regular expression matches each filled-in row, <count> coins
    Given I have <count> coins
    Then the text is "<count>/s"

    Examples:
      | count |
      | 3     |
      | 4     |
