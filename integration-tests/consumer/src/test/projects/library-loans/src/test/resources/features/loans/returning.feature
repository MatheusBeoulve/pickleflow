Feature: Returning books

  Scenario: A returned book goes back on the shelf
    Given the library owns "Dune"
    And "Bruno" borrows "Dune"
    When "Dune" is returned
    Then "Dune" is back on the shelf
