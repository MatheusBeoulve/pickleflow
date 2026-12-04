package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a step parameter type ({@link io.pickleflow.gherkin.model.step.ParameterTypeSchema}), converted by the
 * annotated glue method: wherever a step captures the parameter type's
 * {@linkplain #value() placeholder}, the method takes the captured value, the text of the
 * {@linkplain #valueGroup() value group} with its {@linkplain #escape() escapes} dropped, and returns the parameter's
 * value, whose type is the method's return type. A placeholder a
 * {@linkplain io.pickleflow.gherkin.model.step.ParameterTypeSchema#defaults() built-in parameter type} has, such as
 * {@code {int}}, replaces that type; two methods declaring one placeholder are an error.
 *
 * <pre>{@code
 * @ParameterType(value = "{cents}", regexps = "\\d+")
 * long cents(String value) {
 *     return Long.parseLong(value);
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ParameterType {

    /**
     * @return how step patterns write this parameter type, such as {@code {cents}} or {@code $cents}; it is what the
     *         parameter type is known by
     */
    String value();

    /**
     * @return the regular expressions its text matches, as alternatives; at least one, each one a regular expression
     *         a {@link io.pickleflow.gherkin.model.step.ParameterTypeSchema} takes, since it stands inside step
     *         patterns
     */
    String[] regexps();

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
     * @return a human-readable description of the parameter type
     */
    String description() default "";
}
