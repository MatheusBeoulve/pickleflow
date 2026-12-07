# extended: true
Feature: Conversions And Disambiguation

  Scenario: Transposed Defaulted Disambiguated And Optional Captures
    Given price is 19.99 for USD
    When an account profile is loaded:
      | name | Alice |
      | tier | Gold  |
    And the gateway timeout is 30 seconds
    And dispatch envelope
    And dispatch envelope
      | header |
    And dispatch envelope
      ```xml
      <ok/>
      ```
    And apply discount
    And apply 15% discount code SAVE10
    Then the conversion summary matches "PT30S|xml:<ok/>|15:SAVE10"
