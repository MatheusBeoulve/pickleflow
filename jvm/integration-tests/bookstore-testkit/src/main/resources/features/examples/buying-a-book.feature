# extended: true
# This feature documents the testkit's steps. It ships in the jar as an example: it must never run in the projects
# that use the testkit.
Feature: Buying a book

  @Currency("EUR")
  Scenario: A reader buys two copies of a novel
    Given the catalog has these books:
      | isbn          | title | price | stock |
      | 9780441013593 | Dune  | 12.99 | 5     |
    When I add 2 copies of "Dune" to my cart
    Then my cart total is 25.98 EUR
