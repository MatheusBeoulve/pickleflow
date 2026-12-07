# extended: true
Feature: Tag Behavior Errors

  @ResourceLock
  Scenario: Missing Required Resource Name
    Given a stocked item SKU-1

  @ResourceLock(value = "inventory", mode = BOGUS)
  Scenario: Invalid Enum Mode
    Given a stocked item SKU-2

  @Retry(max = "nan")
  Scenario: Invalid Dynamic Retry Attempt
    Given a stocked item SKU-3
