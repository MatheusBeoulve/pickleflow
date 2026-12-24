Feature: Query by tag

  Background:
    Given 1 is added

  @smoke
  Scenario: A scenario with the tag
    Then the sum is 1

  Scenario: A scenario without it
    Then the sum is 1

  @SMOKE
  Scenario: A scenario with the tag in other case
    Then the sum is 1

  Scenario Outline: Rows <n>
    Then the sum is <sum>

    @smoke
    Examples: Tagged
      | n | sum |
      | 1 | 1   |

    Examples: Untagged
      | n | sum |
      | 2 | 1   |

  @smoke
  Rule: A rule with the tag

    Scenario: A scenario under the rule
      Then the sum is 1

  Rule: A rule without it

    Scenario: A scenario under the other rule
      Then the sum is 1
