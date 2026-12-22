# language: en
Feature: Polyglot Groovy Indexing

  @gv-hook
  Scenario: GroovyObject synthetics are ignored while typed/closure converters and hooks run
    Given a Groovy ledger with 55.25 GBP
    When Groovy loads entries:
      | name  | count |
      | apple | 3     |
      | pear  | 5     |
    And Groovy reads config:
      """yaml
      mode: fast
      """
    Then Groovy ledger equals 55.25 GBP with 2 entries and config "mode: fast"
