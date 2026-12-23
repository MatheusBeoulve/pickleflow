package io.github.pickleflow.injection.guice;

import jakarta.inject.Scope;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * Marks a type or provider binding as scoped to a {@code scenario} {@link io.github.pickleflow.injection.api.Lifetime}.
 */
@Scope
@Documented
@Retention(RetentionPolicy.RUNTIME)
public @interface ScenarioScoped {
}
