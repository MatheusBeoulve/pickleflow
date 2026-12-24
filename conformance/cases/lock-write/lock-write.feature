# extended: true
Feature: The first writer

  @ResourceLock("db")
  Scenario: The first writer's scenario
    Given "db" is used by at most 1 at once

Feature: The second writer

  @ResourceLock("db")
  Scenario: The second writer's scenario
    Given "db" is used by at most 1 at once
