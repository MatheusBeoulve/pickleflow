package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a named Extended Gherkin step parameter type matching
 * {@link io.pickleflow.gherkin.model.step.ParameterTypeSchema}, converted by the annotated glue method: it takes the
 * captured text and returns the parameter's value, whose type is the method's return type, and it is called wherever
 * a step captures the parameter type's {@linkplain #placeholder() placeholder}.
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
     * @return how step patterns write this parameter type, such as {@code $cents}; {@code {name}} when empty
     */
    String placeholder() default "";

    /**
     * @return regular expression alternatives matched by this parameter type
     */
    String[] regexps() default {".*"};

    /**
     * @return which capturing group of the regular expression that matched holds the value the method takes, counting
     *         each one's groups from 1; 0 for the whole match
     */
    int valueGroup() default 0;

    /**
     * @return the character that, in the value, stands before a character meant as itself, such as {@code \}; empty
     *         when the value has no escapes
     */
    String escape() default "";

    /**
     * @return human-readable description exported into vocabulary schemas
     */
    String description() default "";
}
