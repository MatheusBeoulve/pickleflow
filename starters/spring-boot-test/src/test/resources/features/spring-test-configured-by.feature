# extended: true
# language: en
@WithShopSpring
Feature: Spring Boot Test ConfiguredBy End-to-End

  Scenario: First scenario receives Spring bean and layered configuration
    Given a Spring test context configured via meta tag
    Then each scenario receives a fresh Spring scenario bag

  Scenario: Second scenario receives a distinct scenario bag
    Given a Spring test context configured via meta tag
    Then each scenario receives a fresh Spring scenario bag
