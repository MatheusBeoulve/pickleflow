stray text before feature
Feature: Stray Text And Misplaced Backgrounds

  Background:
    Given a stocked item SKU-1

  Background:
    Given a stocked item SKU-2

  Rule: Scoped Rule

    Scenario: Before Background
      Given a stocked item SKU-3

    Background:
      Given a stocked item SKU-4
