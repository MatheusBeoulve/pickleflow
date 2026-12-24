Feature: Steps against their definitions

  Scenario: A step no definition matches
    Given nothing matches this step

  Scenario: A step whose value a placeholder does not accept
    Given I add many items

  Scenario Outline: Outline steps, <count>
    Given I add <count> items
    And I have <count> coins

    Examples:
      | count |
      | 3     |
      | many  |
