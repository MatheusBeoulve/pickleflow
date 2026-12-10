# extended: true
Feature: Expressions And Star Steps
  Covers descriptions, placeholders, expressions, star steps, backticks, escaped pipes, and multiple Examples.

  Rule: Order Rules
    Rule description line

    Scenario: Star Steps And Expressions
      Scenario description line
      Given the environment is "${env}"
      * the environment is "#{1 + 2}"
      * a stocked item SKU-1
      When the total count is 5
      * the order payload is:
        ```json
        {"env": "${env}"}
        ```
      * the following catalog items:
        | a \| b |
        | c \| d |
      Then the order is confirmed

    Scenario Outline: Dual Examples
      Given a stocked item <sku>
      * the following catalog items:
        | <sku> |
      When the order payload is:
        ```json
        {"sku": "<sku>"}
        ```
      Then the receipt includes <sku>

      Examples: First Batch
        | sku    |
        | SKU-10 |

      Examples: Second Batch
        | sku    |
        | SKU-20 |
