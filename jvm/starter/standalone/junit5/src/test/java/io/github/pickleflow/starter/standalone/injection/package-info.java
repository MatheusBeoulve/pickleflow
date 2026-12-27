/**
 * What a step class other than the {@code @GuiceScenarios} class can use of Guice: each scenario of
 * {@code features/guice-step-injection.feature} tries one thing on such a class: field, constant, method and constructor
 * injection, {@code @Named} constructor parameters, providers, the glue of the {@code @GuiceScenarios} class, the
 * module's singletons, and its method interceptors, which apply as Guice builds the class.
 */
@NullMarked
package io.github.pickleflow.starter.standalone.injection;

import org.jspecify.annotations.NullMarked;
