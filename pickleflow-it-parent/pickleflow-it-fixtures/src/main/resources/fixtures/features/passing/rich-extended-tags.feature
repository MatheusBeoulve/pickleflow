# extended: true
@Issue("BUG-1")
@Issue("BUG-2")
@Issue(
  value = "line1\nline2", # inline comment
  tiers = [1, 2, 3]
)
Feature: Rich Extended Tags

  @Issue("RULE-1")
  Rule: Tagged Rules

    @Reintentar(max = 2)
    Scenario Outline: Tagged Examples
      Given a stocked item <sku>
      Then the receipt includes <sku>

      @Issue("EX-1")
      Examples:
        | sku   |
        | SKU-1 |
