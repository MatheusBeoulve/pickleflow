# extended: true
# language: en
@WithShopMicronaut
Feature: Micronaut ConfiguredBy End-to-End

  Scenario: First scenario receives Micronaut bean and layered configuration
    Given a Micronaut context configured via meta tag
    Then each scenario receives a fresh Micronaut scenario bag

  Scenario: Second scenario receives a distinct scenario bag
    Given a Micronaut context configured via meta tag
    Then each scenario receives a fresh Micronaut scenario bag
