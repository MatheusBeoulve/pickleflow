# extended: true
Feature: The first reader

  @ResourceLock(value = "db", mode = READ)
  Scenario: The first reader's scenario
    Given 2 scenarios meet at "the readers"

Feature: The second reader

  @ResourceLock(value = "db", mode = READ)
  Scenario: The second reader's scenario
    Given 2 scenarios meet at "the readers"
