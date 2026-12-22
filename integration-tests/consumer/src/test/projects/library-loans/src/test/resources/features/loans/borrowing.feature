Feature: Borrowing books

  Members borrow books for three weeks, and hold at most three at a time.

  Background:
    Given the library owns these books:
      | Dune             |
      | The Hobbit       |
      | Middlemarch      |
      | Bleak House      |
    And today is "2026-03-02"

  Scenario: A loan lasts three weeks
    When "Ana" borrows "Dune"
    Then "Dune" is due back on "2026-03-23"

  Scenario: Members hold at most three books
    Given "Ana" borrows "Dune"
    And "Ana" borrows "The Hobbit"
    And "Ana" borrows "Middlemarch"
    When "Ana" borrows "Bleak House"
    Then the librarian says "Ana already has 3 books"
