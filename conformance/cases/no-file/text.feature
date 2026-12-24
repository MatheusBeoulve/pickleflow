Feature: A text with no file

  Scenario: Every step type applies, whatever directories it is limited to
    Given I pay
    And I ship
    And I log
    And I refund

  Scenario: Each placeholder names a parameter type limited to directories before one applying everywhere, and the first of those
    Then it costs 3 EUR
    And it costs 3 €
    And it costs 3
