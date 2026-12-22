# An example for the teams that use these steps: it documents them, and runs nowhere.
Feature: Borrowing a book

  Scenario: A loan lasts three weeks
    Given the library owns these books:
      | Dune |
    And today is "2026-03-02"
    When "Ana" borrows "Dune"
    Then "Dune" is due back on "2026-03-23"
