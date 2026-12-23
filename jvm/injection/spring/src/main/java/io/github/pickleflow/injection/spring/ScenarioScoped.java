package io.github.pickleflow.injection.spring;

import org.springframework.context.annotation.Scope;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Spring bean or PickleFlow glue class as scoped to a {@code scenario}
 * {@link io.github.pickleflow.injection.api.Lifetime}.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Scope(SpringObjectContainer.SCENARIO_SCOPE)
public @interface ScenarioScoped {
}
