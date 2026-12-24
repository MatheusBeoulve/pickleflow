Feature: Outline examples

  Scenario Outline: Placeholders in the arguments of <name>
    Given the text:
      """
      <word>
      """
    Then the text is "<word>"
    Given the table:
      | first   | second  |
      | <left>  | <right> |
    Then row 2 column 1 of the table is "<left>"
    And row 2 column 2 of the table is "<right>"

    Examples: The first table
      | name  | word  | left | right |
      | one   | alpha | a    | b     |

    Examples: The second table
      | name  | word  | left | right |
      | two   | beta  | c    | d     |
      | three | gamma | e    | f     |
