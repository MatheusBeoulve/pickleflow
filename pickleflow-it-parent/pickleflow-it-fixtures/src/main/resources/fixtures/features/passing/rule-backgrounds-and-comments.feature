# extended: true
# top comment before feature
@Smoke
# comment between tags
@Issue("RULE-BG-1")
Feature: Rule Backgrounds And Comments

  Background:
    Given a stocked item SKU-1

  Rule: First Rule

    Background:
      # comment inside background
      Given the environment is "staging"

    Scenario: First Rule Scenario
      When the customer buys SKU-1
      # comment between steps
      Then the order is confirmed

  Rule: Second Rule

    Background:
      Given a customer note "rule-two"

    Scenario Outline: Rule Outline
      Given a stocked item <sku>

      # comment before examples
      Examples:
        | sku   |
        # row comment
        | SKU-2 |

# trailing comment at EOF
