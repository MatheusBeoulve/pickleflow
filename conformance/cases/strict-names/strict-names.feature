# extended: true
@owner(team = "payments")
Feature: Strict tag names

  @MAINTAINER(team = "billing")
  Scenario: A declared tag by its alias in other case
    Given a step

  @draft
  Rule: A rule with an undeclared tag

    @wip
    Scenario Outline: An outline with an undeclared tag <n>
      Given a step

      @later
      Examples:
        | n |
        | 1 |
