Feature: How step arguments are converted

  Scenario: Built-in parameter types, primitive and boxed
    Given the integers 7 -12 300000 9000000000 and 123456789012345678901234567890
    And the boxed integers 8 -13 400000 and 9100000000
    And the decimals 1.5 -2.25 and 3.14159265358979323846
    And the boxed decimals 4.5 and -5.75
    And the text "quoted text" and bare-word
    Then the steps received "7|-12|300000|9000000000|123456789012345678901234567890 8|-13|400000|9100000000 1.5|-2.25|3.14159265358979323846 4.5|-5.75 quoted text|bare-word"

  Scenario: Declared parameter types, and the default parameter transformer for anonymous parameters and regex groups
    Given the grade B+
    And the share 42%
    And a wait of 30 seconds
    And a regex wait of 45 seconds
    Then the steps received "B+ 42 PT30S PT45S"

  Scenario: Doc strings as text, as a DocString and by a declared type
    Given the plain text:
      """
      one
      two
      """
    And the markdown:
      """markdown
      # Title
      """
    Then the steps received "one/two Markdown[text=# Title]"

  Scenario: Data tables by entry, row and cell transformers
    Given the books:
      | title | pages |
      | Dune  | 412   |
      | Emma  | 474   |
    And the shelves:
      | north | 3 |
      | south | 5 |
    And the counts:
      | 1 |
      | 2 |
    Then the steps received "[Book[title=Dune, pages=412], Book[title=Emma, pages=474]] [Shelf[name=north, rows=3], Shelf[name=south, rows=5]] [Count[value=1], Count[value=2]]"

  Scenario: Data tables as lists and maps without a transformer
    Given the rows:
      | a | b |
      | 1 | 2 |
    And the records:
      | name | role  |
      | Ana  | admin |
    And the settings:
      | mode  | fast |
      | level | 9    |
    Then the steps received "[[a, b], [1, 2]] [{name=Ana, role=admin}] {level=9, mode=fast}"

  Scenario: A block of type Object takes Cucumber's own DataTable or DocString
    Given a block of anything:
      | a | b |
    And a block of anything:
      """
      text
      """
    Then the steps received "DataTable:[[a, b]] DocString:text"

  Scenario: An empty table cell is null in every table Cucumber passes
    Given the rows:
      | a | |
    And the records:
      | name | role |
      | Ana  |      |
    And the settings:
      | mode |  |
    And the cells:
      | x |
      |   |
    And a block of anything:
      | | y |
    Then the steps received "[[a, null]] [{name=Ana, role=null}] {mode=null} [x, null] DataTable:[[null, y]]"

  Scenario: The default parameter transformer takes every regex group and {} before built-in conversions
    Given a tally of 5
    And a total of 5
    And an anonymous count of 5
    Then the steps received "tally 1005 total 1005 anonymous 1005"

  Scenario: Integers widen to float and double parameters as reflection widens them
    Given the widened numbers 3 15 12 and 1.5
    Then the steps received "3.0|15.0|12.0|1.5"

  Scenario: A regex group holding a group of its own passes its first inner group
    Given a message with key userKey is sent
    And a message is sent
    Then the steps received "key=userKey key=called-with-null"
