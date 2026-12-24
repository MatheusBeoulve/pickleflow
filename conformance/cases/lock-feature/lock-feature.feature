# extended: true
@ResourceLock("files")
Feature: A locked feature

  Scenario: A scenario in the locked feature
    Given "files" is used by at most 1 at once

Feature: A feature with a locked scenario

  @ResourceLock("files")
  Scenario: A locked scenario
    Given "files" is used by at most 1 at once
