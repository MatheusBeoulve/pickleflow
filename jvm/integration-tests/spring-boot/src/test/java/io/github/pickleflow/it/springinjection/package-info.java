/**
 * What a step class other than the {@code @SpringScenarios} class can use of Spring: each scenario of
 * {@code features/injection/spring-step-injection.feature} tries one thing on such a class, as a bean would use it:
 * field, setter and constructor injection, {@code @Value}, qualifiers, {@code @PostConstruct}, the test instance and
 * its mocks, mocks reset between scenarios, the recorded events, {@code @EventListener} methods with their conditions,
 * order and returned events, and {@code @Transactional} step methods; and the test transaction of the
 * {@code @Transactional} context class rolling each scenario back. Another pins that the context, which glue
 * is no bean of, gives no step class.
 *
 * <p>What describes the context, such as {@code @ActiveProfiles} or {@code @Sql}, is an error of the build on such a
 * class, as {@code @Lookup} is on glue that is no bean, so no scenario here tries them: the glue contract cases check
 * them. The package lies outside {@code it.springboot}, so the shop application's component scan leaves its beans
 * out.</p>
 */
package io.github.pickleflow.it.springinjection;
