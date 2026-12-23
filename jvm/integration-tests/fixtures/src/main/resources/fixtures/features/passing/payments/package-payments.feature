Feature: Package Scoped Payments

  Scenario: Process Package Payment
    Given a payment of $25
    When a payment ledger entry:
      | charge |
    Then a payment confirmation:
      """json
      {"status": "ok"}
      """
