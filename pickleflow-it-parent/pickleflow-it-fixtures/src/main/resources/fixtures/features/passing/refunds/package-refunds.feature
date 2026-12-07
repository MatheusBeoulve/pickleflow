Feature: Package Scoped Refunds

  Scenario: Process Package Refund
    Given a payment of EUR-25
    When a payment ledger entry:
      | credit |
    Then a payment confirmation:
      """json
      {"status": "refunded"}
      """
