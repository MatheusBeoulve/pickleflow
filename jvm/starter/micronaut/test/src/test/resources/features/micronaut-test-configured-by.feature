# extended: true
# language: en
@WithShopTest
Feature: Micronaut Test ConfiguredBy End-to-End

  Scenario: A scenario runs as a test of the Micronaut test class
    Given a till in the Micronaut test context
    Then an apple rings up at the mocked price

  Scenario: Another scenario runs as another test of it
    Given a till in the Micronaut test context
    Then an apple rings up at the mocked price
