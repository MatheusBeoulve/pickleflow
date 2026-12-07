Feature: Package Scoped Payments

  Scenario: Settle USD payment
    Given a package transaction of $120
    When recording package ledger:
      | usd-settlement |
    Then the package settlement completes:
      """json
      {"currency":"USD"}
      """
