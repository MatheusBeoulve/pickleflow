# extended: true
@Smoke @BrowserPool
Feature: Hooks Policies And Constraints

  @ResourceLock(value = "inventory", mode = READ)
  Rule: Protected Catalog Rules

    @Retry(max = "${retry.max:2}", mode = FULL)
    @ResourceLock("inventory")
    Scenario: Retried With Lock
      Given a stocked item SKU-1
      When a flaky inventory check passes after 2 attempts
      Then the order is confirmed

    @ResourceLock(value = "inventory", mode = READ)
    Scenario: Concurrent Reader
      Given a stocked item SKU-2
      Then the order is confirmed
