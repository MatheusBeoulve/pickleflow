/**
 * What a step class other than the {@code @CdiScenarios} class can use of CDI: each scenario of
 * {@code features/cdi-step-injection.feature} tries one thing on such a class, none of them a bean: field,
 * initializer and constructor injection, {@code @Named}, {@code Instance}, {@code @PostConstruct}, a plain constructor,
 * the glue of the {@code @CdiScenarios} class injected, observer methods, and the container's interceptors.
 */
@NullMarked
package io.github.pickleflow.starter.cdi.injection;

import org.jspecify.annotations.NullMarked;
