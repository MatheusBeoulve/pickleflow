# extended: true
@Currency("EUR")
Feature: Paying with gift cards

  Background:
    Given the catalog has these books:
      | isbn          | title      | price | stock |
      | 9780441013593 | Dune       | 12.99 | 5     |
      | 9780547928227 | The Hobbit | 10.50 | 3     |
    And these gift cards were sold:
      | code         | balance |
      | GC-1234-5678 | 50.00   |
      | GC-0000-0001 | 10.00   |

  @fraud-check
  Scenario: A gift card pays for the whole order
    When I add 2 copies of "Dune" to my cart
    And I pay with gift card GC-1234-5678
    Then gift card GC-1234-5678 has 24.02 EUR left
    And the payment was checked for fraud

  Scenario: A gift card comes with a message
    When I write on the gift card:
      """text
      Happy birthday, Ana! Enjoy the desert.
      """
    Then the gift card reads "Happy birthday, Ana! Enjoy the desert."
