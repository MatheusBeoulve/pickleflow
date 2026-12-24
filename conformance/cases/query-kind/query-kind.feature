Feature: Query by kind

  Scenario: A plain scenario
    Given a step that passes

  Scenario Outline: An outline row <n>
    Given <n> is added

    Examples:
      | n |
      | 1 |
      | 2 |
