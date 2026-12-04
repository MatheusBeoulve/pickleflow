package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a glue method converting a step's {@link io.pickleflow.gherkin.model.DocString DocString} of the given content
 * types (for example {@code "json"}, {@code "application/json"}, {@code "xml"}) into its return type: it takes the
 * DocString's body as a {@link String} and is called for every step whose bound method takes that type as its trailing
 * argument. Without content types it converts the DocStrings written without one. Two methods converting one content
 * type into one type are an error.
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DocStringType {

    /**
     * @return the content types of the DocStrings it converts; none, the default, for the DocStrings written without
     *         a content type
     */
    String[] value() default {};
}
