Feature: Notes
  A @CucumberContextConfiguration class configures every scenario: glue are Spring beans of the scenario.

  @clean
  Scenario: Searching what an author pinned
    Given "Ada" is an author
    And they pinned:
      | text                  |
      | Cucumber on PickleFlow |
      | Spring glue            |
    When they search for "PickleFlow"
    Then they find:
      | Cucumber on PickleFlow |

  @clean
  Scenario: Pinning a draft signs it
    Given "Grace" is an author
    When they draft "Hello"
    And they pin the draft
    And they search for "Hello"
    Then they find:
      | Hello -- sent from PickleFlow |
    And the draft is the scenario's own

  Scenario: Each scenario writes on its own draft
    Given "Linus" is an author
    When they draft "Fresh"
    Then the draft is the scenario's own
