# extended: true
Feature: Outline And Lint Warnings

  Scenario Outline:

  Scenario Outline: Bad param <missing>
    Given a stocked item <sku>
    Then something unimplemented

    Examples:
      | sku   |
      | SKU-1 |
