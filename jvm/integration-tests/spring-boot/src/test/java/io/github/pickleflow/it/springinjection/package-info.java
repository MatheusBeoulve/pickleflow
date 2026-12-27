/**
 * What a step class other than the {@code @SpringScenarios} class can use of Spring: each scenario of
 * {@code features/injection/spring-step-injection.feature} tries one thing on such a class, as a bean would use it:
 * field, setter and constructor injection, {@code @Value}, qualifiers, {@code @PostConstruct}, the test instance and
 * its mocks, mocks reset between scenarios, the recorded events, {@code @EventListener} methods with their conditions,
 * order and returned events, and {@code @Transactional} step methods; and the test transaction of the
 * {@code @Transactional} context class rolling each scenario back. Others pin what glue, no bean of the context,
 * cannot do: be given by the context, or have a {@code @Lookup} method overridden.
 *
 * <p>What describes the context, such as {@code @ActiveProfiles} or {@code @Sql}, is an error of the build on such a
 * class, so no scenario here tries it: the glue contract cases check it. The package lies outside
 * {@code it.springboot}, so the shop application's component scan leaves its beans out.</p>
 */
package io.github.pickleflow.it.springinjection;
