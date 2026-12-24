Feature: Pending step

  Scenario: A step is pending and the steps after it do not run
    Given a step that passes
    When a step that is pending
    Then a step that passes
