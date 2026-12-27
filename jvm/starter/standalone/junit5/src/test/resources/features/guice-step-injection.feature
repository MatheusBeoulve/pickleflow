@injection
Feature: Step classes other than the @GuiceScenarios class use Guice

  Scenario: @Named fields
    Then a step class gets the binding its @Named field names

  Scenario: Constant fields
    Then a step class gets its constant field

  Scenario: @Inject methods
    Then a step class gets its @Inject method called

  Scenario: Provider
    Then a step class gets a Provider of the singleton

  Scenario: @Named constructor parameters
    Then a step class gets the binding its @Named constructor parameter names

  Scenario: The glue of the @GuiceScenarios class
    Given the @GuiceScenarios class notes "shared"
    Then another step class reads "shared" from the @GuiceScenarios class's glue

  Scenario: Singletons of the module
    When a step class writes "paid" to the ledger
    Then another step class's ledger holds "paid"

  Scenario: Method interceptors of the module
    When a step class runs an @Audited step
    Then the module's interceptor saw the step
