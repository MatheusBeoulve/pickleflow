package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a named Extended Gherkin step parameter type matching
 * {@link io.pickleflow.gherkin.model.step.ParameterTypeSchema}, converted by the annotated glue method: it takes the
 * captured text and returns the parameter's value, and it is called wherever a step captures
 * {@code {name}}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ParameterType {

    /**
     * @return parameter type name referenced as {@code {name}} in step expressions; defaults to the method name when empty
     */
    String value() default "";

    /**
     * @return regular expression alternatives matched by this parameter type
     */
    String[] regexps() default {".*"};

    /**
     * @return human-readable description exported into vocabulary schemas
     */
    String description() default "";
}
