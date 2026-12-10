# extended: true
Feature: First Extended Feature

  @Retry(max = 2)
  Scenario: Extended Scenario
    Given a stocked item SKU-1

# extended: false
@smoke
Feature: Second Standard Feature

  Scenario: Plain Scenario
    Given a stocked item SKU-2
