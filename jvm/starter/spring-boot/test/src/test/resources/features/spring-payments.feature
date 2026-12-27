# language: en
Feature: Scenarios run as Spring tests of a @SpringScenarios class with no steps

  @payments
  Scenario: A payment is booked in the context's ledger
    When 5 is paid
    Then the ledger holds 5
