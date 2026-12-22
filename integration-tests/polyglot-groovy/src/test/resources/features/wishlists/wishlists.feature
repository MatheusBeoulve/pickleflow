# extended: true
@Currency("GBP")
Feature: Wishlists

  Background:
    Given the catalog has these books:
      | isbn          | title                | price | stock |
      | 9780441013593 | Dune                 | 9.99  | 5     |
      | 9780547928227 | The Hobbit           | 7.50  | 3     |
      | 9780140449136 | Crime and Punishment | 8.25  | 2     |
    And my wishlist is:
      | title                | priority |
      | The Hobbit           | 1        |
      | Dune                 | 2        |
      | Crime and Punishment | 3        |

  @notifies
  Scenario: Buying the top wish takes it off the wishlist
    When I move my top wish to the cart
    Then my cart total is 7.50 GBP
    And my wishlist has 2 books
    And the cheapest wish costs 8.25 GBP
    And price alerts are on

  Scenario: Sharing a wishlist with friends
    When I share my wishlist with:
      """yaml
      visibility: friends
      notify: false
      """
    Then my wishlist is visible to "friends"
