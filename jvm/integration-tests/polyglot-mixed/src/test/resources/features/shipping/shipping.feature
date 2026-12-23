# extended: true
@Currency("EUR")
Feature: Shipping

  Scenario: Books bought in Europe ship with a European carrier
    Given the catalog has these books:
      | isbn          | title | price | stock |
      | 9780441013593 | Dune  | 12.99 | 5     |
    And I live in EU-WEST
    When I add "Dune" to my cart
    And I choose DHL-7 for 4.90 EUR
    Then my books go to EU-WEST with DHL-7
    And shipping costs 4.90 EUR
    And my cart total is 12.99 EUR
