# extended: true
@Owner(team = "payments")
Feature: A feature with its owner

  Scenario: A scenario of the owned feature
    Given a step

Feature: A feature without an owner

  @smoke
  Scenario: A scenario of the unowned feature
    Given a step
