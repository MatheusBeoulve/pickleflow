@injection
Feature: Step classes other than the @SpringScenarios class use Spring

  Scenario: @Autowired fields
    Then a step class gets its @Autowired field

  Scenario: @Autowired setters
    Then a step class gets its @Autowired setter called

  Scenario: @Value fields
    Then a step class gets its @Value field

  Scenario: @Value constructor parameters
    Then a step class gets its @Value constructor parameter

  Scenario: @Qualifier constructor parameters
    Then a step class gets the bean its @Qualifier constructor parameter names

  Scenario: @Qualifier
    Then a step class gets the bean its @Qualifier names

  Scenario: ObjectProvider, Optional and List
    Then a step class gets an ObjectProvider, an Optional and a List of beans

  Scenario: @Resource
    Then a step class gets the bean its @Resource names

  Scenario: Environment and ApplicationContext
    Then a step class gets the Environment and the ApplicationContext

  Scenario: @PostConstruct
    Then a step class has its @PostConstruct method called

  Scenario: The test instance
    Given the @SpringScenarios class notes "shared"
    Then another step class reads "shared" from the test instance

  Scenario: The mock of the @SpringScenarios class
    When another step class stubs the payment gateway to decline
    Then the checkout declines
    And the @SpringScenarios class sees the same mock

  Scenario: A mock starts unstubbed in one scenario
    Given the payment gateway mock answers its default
    When another step class stubs the payment gateway to approve
    Then the checkout approves

  Scenario: A mock starts unstubbed in another scenario
    Given the payment gateway mock answers its default
    When another step class stubs the payment gateway to approve
    Then the checkout approves

  Scenario: Recorded application events
    When an order for "tea" is placed
    Then another step class sees 1 recorded OrderPlaced event

  Scenario: @EventListener methods
    When an order for "tea" is placed
    Then a step class's @EventListener method heard "tea"

  Scenario: @EventListener conditions, order and the events listeners return
    When an order for "cake" is placed
    Then a step class's @EventListener methods heard, in order, "ship cake, shipped cake, cake"

  Scenario: Each event of a collection a listener returns is published in turn
    When an order for "gift" is placed
    Then a step class's @EventListener methods heard, in order, "wrap gift, shipped gift, shipped gift card, gift"

  Scenario: The event a listener's completion stage gives is published once it completes
    When an order for "later" is placed
    Then a step class's @EventListener methods heard, in order, "promise later, shipped later, later"

  Scenario: A test transaction rolls back one scenario's writes
    Given no orders are stored
    When an order for "tea" is placed
    Then 1 order is stored

  Scenario: A test transaction rolls back another scenario's writes
    Given no orders are stored
    When an order for "coffee" is placed
    Then 1 order is stored

  Scenario: @Transactional step methods
    Then a step method's own @Transactional applies

  Scenario: The context gives no step class
    Then the context has no step class to give
