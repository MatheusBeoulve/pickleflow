# extended: true
Feature: Tag Syntax Errors

  @Issue("BUG-1")@Smoke
  Scenario: Adjacent Tags
    Given a stocked item SKU-1

  @
  Scenario: Empty At Tag
    Given a stocked item SKU-1

  @Retry(max = 1, max = 2)
  Scenario: Repeated Attribute
    Given a stocked item SKU-1

  @Retry(max = null)
  Scenario: Null Attribute
    Given a stocked item SKU-1

  @Issue("bad \q escape")
  Scenario: Invalid Escape
    Given a stocked item SKU-1

  @Retry(max = 1 mode = FULL)
  Scenario: Missing Comma
    Given a stocked item SKU-1

  @Retry(
    max = 1
  Scenario: Unclosed Tag Block
    Given a stocked item SKU-1

  @Smoke
