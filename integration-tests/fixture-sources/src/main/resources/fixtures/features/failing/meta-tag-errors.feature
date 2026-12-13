# extended: true
@Retry(max = 1)
Feature: Invalid Meta Tags

  @Retry
  Scenario: Missing Required Attribute
    Given a stocked item SKU-1

  @Retry(max = 1, unknown = 2)
  Scenario: Unknown Attribute
    Given a stocked item SKU-1

  @Retry(max = "oops")
  Scenario: Wrong Attribute Type
    Given a stocked item SKU-1

  @Retry(max = 1) @Retry(max = 2)
  Scenario: Repeated Non-Repeatable Tag
    Given a stocked item SKU-1
