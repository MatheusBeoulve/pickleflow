Feature: A shop till on cucumber-guice

  Scenario: Glue classes share the scenario's basket
    Given Ana puts 2 apples in the basket
    And Ana puts 3 pears in the basket
    Then the basket holds 5 items
    And the receipt reads "5 items for Ana"
    And the receipt greets "Welcome to the shop"

  Scenario: Each scenario has a basket of its own
    Given Bruno puts 1 melon in the basket
    Then the basket holds 1 item
    And the receipt reads "1 item for Bruno"

  Scenario: An object the module leaves unscoped is new each time it is provided
    Then two coupons provided are different

  Scenario: The injector's singleton serves the whole scenario
    Then the till counted this scenario once
