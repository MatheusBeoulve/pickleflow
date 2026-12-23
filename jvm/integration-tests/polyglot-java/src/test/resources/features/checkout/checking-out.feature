# extended: true
@Currency("EUR")
Feature: Checking out

  Background:
    Given the catalog has these books:
      | isbn          | title      | price | stock |
      | 9780441013593 | Dune       | 12.99 | 5     |
      | 9780547928227 | The Hobbit | 10.50 | 3     |

  Scenario Outline: The cart adds up the copies
    When I add <copies> copies of "Dune" to my cart
    Then my cart total is <total>

    Examples:
      | copies | total     |
      | 1      | 12.99 EUR |
      | 3      | 38.97 EUR |

  @Inventory
  @PaymentSandbox
  Scenario: Checking out takes the books off the shelf
    When I add 2 copies of "The Hobbit" to my cart
    And I check out
    Then my order of 21.00 EUR is confirmed
    And "The Hobbit" has 1 copies left

  @Inventory(READ)
  Scenario: Asking for more copies than there are
    When I add 4 copies of "The Hobbit" to my cart
    Then I am told "The Hobbit" is out of stock

  @Retry
  @PaymentSandbox
  Scenario: The payment sandbox is slow to wake up
    When I add "Dune" to my cart
    And I check out
    Then my order of 12.99 EUR is confirmed
    And the payment sandbox accepted the payment
