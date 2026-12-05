# extended: true
Feature: Table And Argument Errors

  | loose |

  """
  loose
  """

  Scenario: Row Not Closed
    Given the following catalog items:
      | sku

  Scenario: Repeated Argument
    Given the following catalog items:
      | sku   |
      | SKU-1 |
      """
      extra
      """

  Scenario: Argument Without Step
    | orphan |
