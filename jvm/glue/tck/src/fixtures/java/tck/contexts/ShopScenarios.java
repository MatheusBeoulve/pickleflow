package tck.contexts;

import io.github.pickleflow.platform.api.ConfiguredBy;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Composed: the class carrying it gives the scenarios it applies to their context. */
@ConfiguredBy(value = ShopContext.class, exclusive = "tck.contexts.Mock",
        exclusiveOnClass = {"tck.contexts.Setting", "tck.contexts.Bootstrap"})
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ShopScenarios {
}
