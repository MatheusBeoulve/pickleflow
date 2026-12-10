# language: zz
# extended: maybe
Feature: Header And Directive Errors

  Examples:

  Given a stocked item SKU-1

  Scenario: First
    Given a stocked item SKU-1

  Background:
    Given a stocked item SKU-2
