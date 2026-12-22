# extended: true
Feature: Weekly discount

  The discount of the week is set in pickleflow.properties, as operations sets it in production.

  Background:
    Given the catalog has these books:
      | isbn          | title | price | stock |
      | 9780441013593 | Dune  | 20.00 | 5     |

  @Retry(attempts = 2)
  Scenario: The till takes this week's discount off the total
    When I add "Dune" to my cart
    And the till applies this week's discount
    Then the receipt reads "weekly discount 15%"
    And the receipt reads "total 17.00 USD"
    And the loyalty service recorded my visit
