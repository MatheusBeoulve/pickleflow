# extended: true
Feature: Cross Argument Mismatch

  Scenario: Table Step Given DocString
    Given the following catalog items:
      """
      wrong
      """

  Scenario: DocString Step Given Table
    When the order payload is:
      | wrong |

  Scenario: DocString Step Missing DocString
    When the order payload is:

  Scenario: Plain Step Given Table
    Then the order is confirmed
      | extra |
