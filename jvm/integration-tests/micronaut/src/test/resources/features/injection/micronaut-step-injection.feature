@injection
Feature: Step classes other than the @MicronautScenarios class use Micronaut

  Scenario: @Inject fields
    Then a step class gets its @Inject field

  Scenario: @Inject setters
    Then a step class gets its @Inject setter called

  Scenario: @Value fields
    Then a step class gets its @Value field

  Scenario: @Value constructor parameters
    Then a step class gets its @Value constructor parameter

  Scenario: @Named fields
    Then a step class gets the bean its @Named field names

  Scenario: @Named constructor parameters
    Then a step class gets the bean its @Named constructor parameter names

  Scenario: Provider, BeanProvider, Optional and List
    Then a step class gets a Provider, a BeanProvider, an Optional and a List of beans

  Scenario: Environment and ApplicationContext
    Then a step class gets the Environment and the ApplicationContext

  Scenario: @PostConstruct
    Then a step class has its @PostConstruct method called

  Scenario: A step class with no Micronaut annotation
    Then a step class with no Micronaut annotation gets its constructor's bean

  Scenario: The test instance
    Given the @MicronautScenarios class notes "shared"
    Then another step class reads "shared" from the test instance

  Scenario: The mock of the @MicronautScenarios class
    When another step class stubs the payment gateway to decline
    Then the checkout declines
    And the @MicronautScenarios class sees the same mock

  Scenario: A mock starts unstubbed in one scenario
    Given the payment gateway mock answers its default
    When another step class stubs the payment gateway to approve
    Then the checkout approves

  Scenario: A mock starts unstubbed in another scenario
    Given the payment gateway mock answers its default
    When another step class stubs the payment gateway to approve
    Then the checkout approves

  Scenario: @EventListener methods
    When an order for "tea" is placed
    Then a step class's @EventListener method heard "tea"

  Scenario: A test transaction rolls back one scenario's writes
    Given no orders are stored
    When an order for "tea" is placed
    Then 1 order is stored

  Scenario: A test transaction rolls back another scenario's writes
    Given no orders are stored
    When an order for "coffee" is placed
    Then 1 order is stored

  Scenario: The context gives no step class without a bean definition
    Then the context has no step class without a bean definition to give

  Scenario: The context makes its own object of a step class with a bean definition
    Then the context gives a new object of a step class with a bean definition, not the scenario's
