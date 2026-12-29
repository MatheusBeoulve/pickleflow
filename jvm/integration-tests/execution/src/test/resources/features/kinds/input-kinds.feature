Feature: Input kinds the generated code converts

  Scenario: Input kind: built-in parameter types, parsed into each type they fit
    Given the integers 7 -12 300000 9000000000 and 123456789012345678901234567890
    And the boxed integers 8 -13 400000 and 9100000000
    And the widened integers 9 -14 and 500000
    And the decimals 1.5 -2.25 and 3.14159265358979323846
    And the boxed decimals 4.5 and -5.75 and the widened 6.5
    And the flags true and FALSE
    And the text "quoted text" and bare-word

  Scenario: Input kind: declared and default parameter types
    Given the grade B+ from an instance converter
    And the share 42% from a static converter returning a primitive
    And the boxed share 7% from the same converter
    And the wait is 30 seconds, by the default converter

  Scenario: Input kind: doc strings as text, declared types and the default converter
    Given the note reads:
      """
      plain text
      on two lines
      """
    And the markdown reads:
      """markdown
      # Title
      """
    And the payload reads:
      """yaml
      key: value
      """

  Scenario: Input kind: data tables as they are, by instance and static converters, and by the default converter
    Given the raw table:
      | a | b |
      | 1 | 2 |
    And the books:
      | title | pages |
      | Dune  | 412   |
      | Emma  | 474   |
    And the shelves:
      | north | 3 |
      | south | 5 |
    And the settings:
      | mode  | fast |
      | level | 9    |
