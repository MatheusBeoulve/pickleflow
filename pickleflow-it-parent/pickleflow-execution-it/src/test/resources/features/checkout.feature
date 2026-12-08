# extended: true
@Smoke
Feature: Store Checkout Lifecycle

  Background:
    Given a configured tenant ${tenant:acme}

  Scenario: Primary shopper cart stays isolated
    Given the shopper checks out SKU-101
    When adding customer note "primary"
    Then only one item SKU-101 is in the scenario cart
    And the checkout completes for tenant acme

  Rule: Parallel Isolation and Concurrency Rules

    Scenario: Secondary shopper cart stays isolated
      Given the shopper checks out SKU-202
      When adding customer note "secondary"
      Then only one item SKU-202 is in the scenario cart
      And the checkout completes for tenant acme

    @Retry(max = "${retry.max:2}", mode = FULL)
    Scenario: Unstable payment gateway recovers with retry and expressions
      Given the catalog includes SKU-301
      When an unstable payment gateway succeeds on attempt 2
      And submitting payload:
        """json
        {"sum": "#{1 + 2}", "feature": "#{#feature.name}"}
        """
      Then only one item SKU-301 is in the scenario cart

    @ResourceLock(value = "inventory", mode = WRITE)
    Scenario: Exclusive inventory write one
      Given the catalog includes SKU-401
      When an exclusive inventory update runs for 35 ms
      Then the checkout completes for tenant acme

    @ResourceLock("inventory")
    Scenario: Exclusive inventory write two
      Given the catalog includes SKU-402
      When an exclusive inventory update runs for 35 ms
      Then the checkout completes for tenant acme

    @ResourceLock(value = "inventory", mode = READ)
    Scenario: Concurrent inventory read
      Given the catalog includes SKU-403
      Then only one item SKU-403 is in the scenario cart

    @BrowserPool
    Scenario: Pooled browser session one
      Given the catalog includes SKU-501
      When a pooled browser session runs for 40 ms
      Then the checkout completes for tenant acme

    @BrowserPool
    Scenario: Pooled browser session two
      Given the catalog includes SKU-502
      When a pooled browser session runs for 40 ms
      Then the checkout completes for tenant acme

    @BrowserPool
    Scenario: Pooled browser session three
      Given the catalog includes SKU-503
      When a pooled browser session runs for 40 ms
      Then the checkout completes for tenant acme

    Scenario Outline: Stocked catalog outline for <sku>
      Given a stocked table:
        | sku   | qty |
        | <sku> | 1   |
      Then only one item <sku> is in the scenario cart
      And the checkout completes for tenant acme

      Examples:
        | sku     |
        | SKU-601 |
        | SKU-602 |
