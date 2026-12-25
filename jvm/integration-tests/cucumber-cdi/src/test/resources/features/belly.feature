Feature: A belly on CDI

  Scenario: Step classes share the scenario's application-scoped belly
    Given I have 4 cukes in my belly
    And I eat 2 more cukes
    Then there are 6 cukes in my belly

  Scenario: Each scenario has a container, and so a belly, of its own
    Then there are 0 cukes in my belly
    And the belly was made in this scenario's container

  Scenario: Glue that is no bean is added as one, injected
    Given I have 1 cukes in my belly
    Then the waiter counts 1 cukes
