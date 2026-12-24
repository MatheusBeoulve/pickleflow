Feature: Regular expression steps

  Scenario: Each outermost group passes one argument
    Given the numbers 2 and 3 are added
    Then the sum is 5

  Scenario: A group inside another is part of it
    Given the date 12-25 is kept
    Then the text is "12-25"

  Scenario: An optional group that takes part passes its text
    Given I have 2 coins
    Then the text is "2/s"

  Scenario: An optional group that takes no part still passes its argument, with no value
    Given I have 1 coin
    Then the text is "1/none"
