# language: en
Feature: Polyglot Kotlin Indexing without kapt

  @kt-hook
  Scenario: Data classes, parameter types, tables, docstrings, hooks, and observers
    Given a Kotlin account with 99.95 USD
    And Kotlin object logs "jvm-static-ok"
    When Kotlin processes 4 events for "checkout"
    And Kotlin submits orders:
      | item   | qty |
      | mug    | 2   |
      | kettle | 1   |
    And Kotlin attaches note:
      """text
      shipped-via-kotlin
      """
    Then the Kotlin account holds 99.95 USD with 4 events
    And Kotlin recorded 2 orders and note "shipped-via-kotlin"
    And Kotlin observer saw scenarios
