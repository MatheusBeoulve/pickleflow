/**
 * What a step class other than the {@code @MicronautScenarios} class can use of Micronaut: each scenario of
 * {@code features/injection/micronaut-step-injection.feature} tries one thing on such a class, as a bean would use it:
 * field, setter and constructor injection, {@code @Value}, qualifiers, {@code @PostConstruct}, a class with no
 * annotation, the test instance and its mocks, mocks reset between scenarios, {@code @EventListener} methods, and the
 * test transaction rolling each scenario back.
 *
 * <p>What describes the context, such as {@code @Property} on the class, is an error of the build on such a class, so
 * no scenario here tries it: the glue contract cases check it. Its beans require {@code injection.db}, which only
 * those scenarios' context sets.</p>
 */
package io.github.pickleflow.it.micronautinjection;
