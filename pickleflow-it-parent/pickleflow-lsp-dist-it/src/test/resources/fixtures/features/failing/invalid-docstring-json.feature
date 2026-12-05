# extended: true
Feature: Invalid Json DocString

  Scenario: Broken JSON Payload
    When the order payload is:
      ```json
      {"sku": "SKU-1", "qty": }
      ```
