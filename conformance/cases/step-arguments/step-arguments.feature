Feature: Step arguments

  Scenario: A doc string reaches its step
    Given the text:
      """
      first line
      second line
      third line
      """
    Then the text has 3 lines

  Scenario: A data table reaches its step
    Given the table:
      | name  | count |
      | apple | 1     |
      | pear  | 2     |
    Then the table has 3 rows

  Scenario: A count that does not match fails with its message
    Given the table:
      | only |
    Then the table has 2 rows
