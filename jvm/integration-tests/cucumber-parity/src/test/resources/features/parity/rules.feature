Feature: Rules

  Background:
    Given a till with 1 coins

  @adding
  Rule: Adding coins
    Background:
      Given 1 coins are added

    Example: One rule's scenario
      When 1 coins are added
      Then the till has 3 coins

    Scenario Outline: A rule's outline adds <added>
      When <added> coins are added
      * the till has <total> coins

      @tagged-examples
      Examples:
        | added | total |
        | 1     | 3     |

  Rule: Without a background
    Example: Another rule's scenario
      Then the till has 1 coins
