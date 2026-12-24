Feature: The glue's own parameter types

  Scenario: A parameter type's glue turns its text into the value
    Given the color red is kept
    Then the text is "RED"

  Scenario: A parameter type's value group is the text it passes
    Given the product SKU-tea is kept
    Then the text is "tea"

  Scenario: A text its parameter type does not match leaves the step undefined
    Given the color purple is kept
    Then the text is "PURPLE"
