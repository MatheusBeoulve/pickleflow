# extended: true
@Currency("EUR")
Feature: Member prices

  Members get a discount on every book, whatever is in their cart.

  Background:
    Given the catalog has these books:
      | isbn          | title | price | stock |
      | 9780441013593 | Dune  | 12.99 | 5     |

  @SignedIn(name = "Ana", membership = PREMIUM)
  Scenario: Premium members get ten percent off
    Then I am signed in as "Ana"
    And "Dune" costs me 11.69 EUR

  @SignedIn(name = "Bruno")
  Scenario: Readers get five percent off
    Then "Dune" costs me 12.34 EUR
