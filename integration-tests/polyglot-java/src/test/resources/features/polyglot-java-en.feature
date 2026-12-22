# extended: true
# language: en
Feature: Polyglot Java Indexing

  @JavaRetry(max = 2, mode = SAFE)
  @java-hooked
  Scenario: Converters, hooks, composed steps, and policies run without javac APT
    Given a Java wallet with 42.50 EUR
    And library catalog contains SKU-J100 with stock 5
    When Java adds 3 items with tax 0.21 and big 98765432109876543210
    And Java receives line items:
      | item | qty |
      | pen  | 2   |
      | book | 1   |
    And Java receives payload:
      """json
      {"ok":true}
      """
    And a flaky Java call succeeds on attempt 2
    Then the Java wallet holds 42.50 EUR and 3 items
    And Java recorded 2 line items and payload "{\"ok\":true}"
    And library records SKU SKU-J100

  Scenario: Transpose, default converter, and ANY block step
    When Java receives transposed pairs:
      | k | v42 |
    Then Java last key is "v42"
    When Java accepts defaulted code "TAG-9"
    Then Java last key is "TAG-9"
    Given Java wildcard step "any-ok"
    Then Java last key is "any-ok"

  Scenario Outline: Outline execution
    Given Java runs outline value "<label>" and number <num>

    Examples:
      | label | num |
      | alpha | 1   |
      | beta  | 2   |
