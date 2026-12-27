@billing
Feature: Basics
  A description of the feature,
  over two lines.

  Background:
    Given a till with 10 coins

  @smoke @fast
  Scenario: Passing steps
    A description of the scenario.

    When 5 coins are added
    Then the till has 15 coins

  Scenario: A failing step skips the rest
    When 5 coins are added
    Then the till has 99 coins
    And the till is closed

  Scenario: A pending step
    When the till is audited
    Then the till has 10 coins

  Scenario: A step whose assumption does not hold skips the rest
    When the till is opened on a sunday
    Then the till has 10 coins

  Scenario: An undefined step
    When something nobody wrote happens
    Then the till has 10 coins

  Scenario Outline: Adding <added> coins
    When <added> coins are added
    Then the till has <total> coins

    @first
    Examples: Small amounts
      | added | total |
      | 1     | 11    |
      | 2     | 12    |

    Examples:
      | added | total |
      | 3     | 13    |
