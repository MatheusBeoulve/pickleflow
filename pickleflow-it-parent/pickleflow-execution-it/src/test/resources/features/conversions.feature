Feature: Conversions, Transposition, Disambiguation, and Regex Captures

  Scenario: Numeric widening, transposed table, default converter, and empty dispatch
    Given a configured tenant acme
    When pricing 12.5 units for 4 cycles
    And loading transposed profile:
      | name | Alice |
      | tier | VIP   |
    And the gateway timeout is 30 seconds
    And dispatch envelope
    And apply voucher
    Then the conversion summary contains "50.0|PT30S|none|null:null:null|Alice/VIP"

  Scenario: Table envelope disambiguation and optional regex captures
    When dispatch envelope
      | table-order-1 |
    And apply 15% voucher SAVE10 at 2.50
    Then the conversion summary contains "table:table-order-1|15:SAVE10:2.50"

  Scenario: Xml docstring envelope disambiguation
    When dispatch envelope
      """xml
      <order id="7"/>
      """
    Then the conversion summary contains "xml:<order id=\"7\"/>"
