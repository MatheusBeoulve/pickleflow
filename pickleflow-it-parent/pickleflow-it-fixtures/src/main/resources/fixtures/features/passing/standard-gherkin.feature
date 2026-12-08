@plain
Feature: Standard Shop

  Background:
    Given a stocked item SKU-1

  Rule: Direct Orders

    Scenario: DataTable and DocString
      Given the following catalog items:
        | sku   |
        | SKU-2 |
      When the order payload is:
        """json
        {"sku": "SKU-2"}
        """
      Then the order is confirmed

    Scenario Outline: Bulk Purchase
      When the customer buys <sku>
      Then the receipt includes <sku>

      Examples:
        | sku   |
        | SKU-3 |
