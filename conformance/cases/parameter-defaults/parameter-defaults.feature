Feature: Default parameter types

  Scenario: Whole numbers may be negative
    Given -3 is added
    And 5 is added
    Then the sum is 2

  Scenario: A word is text without whitespace
    Given the word Lamp-XL is kept
    Then the text is "Lamp-XL"

  Scenario: A string's value is the text inside its quotes, without its escapes
    Given the quote "Lamp \"XL\"" is kept
    Then the text is 'Lamp "XL"'

  Scenario: A string may be in single quotes
    Given the quote 'it\'s' is kept
    Then the text is "it's"

  Scenario: The anonymous placeholder takes any text
    Given everything after the colon is kept: a b {c}
    Then the text is "a b {c}"

  Scenario: Decimals may be negative, start with a point or have an exponent
    Then 1.5 is 150 hundredths
    And -2.25 is -225 hundredths
    And .5 is 50 hundredths
    And 1e3 is 100000 hundredths
