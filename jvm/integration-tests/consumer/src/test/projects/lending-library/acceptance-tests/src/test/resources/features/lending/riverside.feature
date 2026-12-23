# extended: true
@Branch("Riverside")
Feature: Lending at the Riverside branch

  Background:
    Given the library owns these books:
      | Dune       |
      | The Hobbit |
    And today is "2026-03-02"

  Scenario: A member borrows a book at the branch
    When "Ana" borrows "Dune"
    Then "Dune" is due back on "2026-03-23"
    And the loan is made at the "Riverside" branch

  @Retry(attempts = 2)
  Scenario: The branch catalog lists new loans
    When "Bruno" borrows "The Hobbit"
    Then the branch catalog lists the loan
