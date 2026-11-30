package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a named Extended Gherkin step parameter type matching {@link io.pickleflow.gherkin.model.step.ParameterTypeSchema},
 * backed by a converter method or {@link ParameterConverter} implementation.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface ParameterType {

    /**
     * @return parameter type name referenced as {@code {name}} in step expressions; defaults to the method or simple
     *         class name when empty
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
