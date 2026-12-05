# extended: true
Feature: More Tag Errors

  @Smoke 123)
  Scenario: Bare Token After Tag
    Given a stocked item SKU-1

  @Issue(value = "x", tiers = [[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[1]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]])
  Scenario: Too Deep Tag
    Given a stocked item SKU-1

  @Retry(mx = 2)
  Scenario: Typo Attribute
    Given a stocked item SKU-1
