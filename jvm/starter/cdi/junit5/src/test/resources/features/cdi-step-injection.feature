@injection
Feature: Step classes other than the @CdiScenarios class use CDI

  Scenario: @Inject fields
    Then a step class gets its @Inject field

  Scenario: @Named fields
    Then a step class gets the bean its @Named field names

  Scenario: @Inject initializer methods
    Then a step class gets its @Inject initializer method called

  Scenario: Instance
    Then a step class gets an Instance of a bean

  Scenario: @PostConstruct
    Then a step class has its @PostConstruct method called

  Scenario: A step class with no CDI annotation
    Then a step class with no CDI annotation gets its constructor's bean

  Scenario: The glue of the @CdiScenarios class
    Given the @CdiScenarios class notes "shared"
    Then another step class reads "shared" from the @CdiScenarios class's glue

  Scenario: Observer methods
    Given a step class observes the orders
    When an order for "tea" is placed
    Then a step class's observer method heard "tea"

  Scenario: Interceptors of the container
    When a step class runs an @Audited step
    Then the container's interceptor saw the step
