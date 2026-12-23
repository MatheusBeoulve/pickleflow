package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.annotation.Bean;
import jakarta.inject.Scope;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Micronaut bean as scoped to a {@code scenario} {@link io.github.pickleflow.injection.api.Lifetime}.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Scope
@Bean
public @interface ScenarioScoped {
}
