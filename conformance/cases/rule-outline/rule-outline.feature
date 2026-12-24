Feature: Rule outline

  Rule: An outline in a rule runs the rule's background in each row

    Background:
      Given 10 is added

    Scenario Outline: Adding <n>
      When <n> is added
      Then the sum is <sum>

      Examples:
        | n | sum |
        | 1 | 11  |
        | 2 | 12  |
