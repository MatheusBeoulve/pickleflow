Feature: Step keywords

  Scenario: And, But and * run like the step before them
    Given 1 is added
    And 2 is added
    But 3 is added
    * the sum is 6
