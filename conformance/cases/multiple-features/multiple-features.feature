# extended: true
Feature: The first feature

  Background:
    Given 5 is added

  Scenario: The first feature's background
    Then the sum is 5

Feature: The second feature

  Scenario: Nothing of the first feature carries over
    Then the sum is 0
