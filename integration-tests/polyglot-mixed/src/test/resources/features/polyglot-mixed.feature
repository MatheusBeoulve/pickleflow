# language: en
Feature: Mixed Java + Kotlin + Groovy + Library Jandex Glue

  Scenario: Single scenario shares parameter converters and steps across all three JVM languages and a library jar
    Given library catalog contains SKU-MX42 with stock 12
    When Kotlin routes SKU SKU-MX42 to region US-EAST
    And Groovy ships region US-EAST via CAR-77
    Then Java confirms carrier CAR-77 delivered SKU SKU-MX42
    And library records SKU SKU-MX42
