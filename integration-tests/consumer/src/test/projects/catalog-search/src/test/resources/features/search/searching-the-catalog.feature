Feature: Searching the catalog

  Background:
    Given the catalog lists these books:
      | The Lord of the Rings |
      | The Hobbit            |
      | Lord of the Flies     |
      | Dune                  |

  Scenario: Results come a page at a time
    When I search for "lord"
    Then I find 2 books
    And the first one is "Lord of the Flies"

  Scenario: Searching ignores case
    When I search for "DUNE"
    Then I find 1 books
