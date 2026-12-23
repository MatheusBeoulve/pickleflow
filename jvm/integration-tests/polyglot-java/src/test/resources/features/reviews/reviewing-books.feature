# extended: true
@moderation
Feature: Reviewing books

  Background:
    Given the catalog has these books:
      | isbn          | title      | price | stock |
      | 9780441013593 | Dune       | 12.99 | 5     |
      | 9780547928227 | The Hobbit | 10.50 | 3     |

  Scenario: Readers see the reviews of a book
    Given "Dune" has this review:
      | reader | Ana             |
      | stars  | 5               |
      | text   | Still the best. |
    And "Dune" has this review:
      | reader | Bruno               |
      | stars  | 4                   |
      | text   | Long, but worth it. |
    When I read the reviews of "Dune"
    Then I see 2 reviews of "Dune"
    And the average rating of "Dune" is "4.5 stars"

  Scenario: Reviews arrive from the reviews service
    When the reviews service sends:
      """json
      [
        {"title": "The Hobbit", "reader": "Carla", "stars": 5},
        {"title": "The Hobbit", "reader": "Davi", "stars": 3}
      ]
      """
    And I read the reviews of "The Hobbit"
    Then the average rating of "The Hobbit" is "4.0 stars"

  Scenario: A moderator hides an abusive review
    Given "Dune" has this review:
      | reader | Eve                 |
      | stars  | 1                   |
      | text   | Buy cheap watches!! |
    When a moderator hides the review by "Eve"
    And I read the reviews of "Dune"
    Then I see 0 reviews of "Dune"
