# extended: true
@Owner(team = "payments")
Feature: A feature whose owner covers its scenarios

  Scenario: A scenario covered by its feature
    Given a step

Feature: A feature without an owner

  @Owner(team = "billing")
  Scenario: A scenario with its own owner
    Given a step

  Scenario: A scenario with no owner
    Given a step
