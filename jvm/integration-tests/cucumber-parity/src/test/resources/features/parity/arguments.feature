Feature: Step arguments and what scenarios publish

  Scenario: A doc string
    Given the note:
      """text/markdown
      # Receipt
      Two lines.
      """
    Then the note has 2 lines

  Scenario: A data table
    Given the prices:
      | item  | price |
      | tea   | 3     |
      | cake  | 4     |
    Then the prices hold 2 items

  Scenario: A typed list argument
    Given the entries:
      | tea  |
      | cake |
    Then the prices hold 2 items

  Scenario: Attachments and logs
    When the scenario attaches a screenshot
    And the scenario logs "counted"
