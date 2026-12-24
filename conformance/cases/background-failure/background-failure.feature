Feature: Background failure

  Background:
    Given a step that fails with "background broke"

  Scenario: A failing background step fails its scenario
    Then a step that passes

  Scenario: The next scenario runs the background again
    Then a step that passes
