Feature: Ledger

  Scenario: Glue whose converters cannot serve it
    Given the ledger books 12
    And the books receive entries:
      | rent |
