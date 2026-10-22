package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class as an Extended Gherkin glue container supplying {@link Step}, {@link Middleware}, {@link OnEvent}, or
 * converter declarations for compile-time wiring.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Glue {

    /**
     * Visibility metadata used by IDE and tooling integrations when indexing glue declarations. Runtime discovery does
     * not restrict execution by visibility.
     */
    enum Visibility {
        /** Scoped to the current project/module. */
        PROJECT,
        /** Intended as reusable library glue across modules. */
        LIBRARY
    }

    /**
     * @return tooling visibility scope for this glue class
     */
    Visibility _visibility() default Visibility.PROJECT;
}
