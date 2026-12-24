Feature: A vocabulary's own notation

  Scenario: Steps match its placeholders, and a string's escapes are part of no step
    Given I add 3 items named "Lamp \"XL\""

  Scenario: Its parameter types are the whole set, so text like a default placeholder is plain text
    Given I have {int} coins
    And I have 3 coins
