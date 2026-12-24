Feature: Data table escapes

  Scenario: Escaped pipes and backslashes, and an empty cell
    Given the table:
      | a \| b | c \\ d |  |
    Then row 1 column 1 of the table is "a | b"
    And row 1 column 2 of the table is "c \\ d"
    And row 1 column 3 of the table is ""
