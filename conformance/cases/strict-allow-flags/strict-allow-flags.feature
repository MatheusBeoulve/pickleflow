# extended: true
@Owner(team = "payments", lead = "ana")
Feature: Strict tags allow flags

  @smoke
  Scenario: A flag no tag type declares
    Given a step

  @Unknown("x")
  Scenario: A tag with a value no tag type declares
    Given a step

  @Retry(attempts = 2)
  Scenario: A declared tag
    Given a step
