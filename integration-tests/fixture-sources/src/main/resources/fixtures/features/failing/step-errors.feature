# extended: true
Feature: Step Glue Errors

  Scenario: Ambiguous Step
    Given a stocked item SKU-1
    When the customer cancels order 7

  Scenario: Missing Required DataTable
    Given the following catalog items:

  Scenario: Unexpected DocString
    When the customer buys SKU-1
      """
      unexpected
      """
