Feature: Package Scoped Refunds

  Scenario: Settle EUR refund
    Given a package transaction of EUR-75
    When recording package ledger:
      | eur-refund |
    Then the package settlement completes:
      """json
      {"currency":"EUR"}
      """
