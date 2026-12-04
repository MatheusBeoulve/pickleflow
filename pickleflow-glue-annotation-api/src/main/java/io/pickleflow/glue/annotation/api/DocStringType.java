package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a glue method converting a step's {@code DocString} of the given content types (for example {@code "json"},
 * {@code "application/json"}, {@code "xml"}) into its return type: it is called for every step whose
 * bound method takes that type as its trailing argument.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DocStringType {

    /**
     * @return DocString content types accepted by this converter
     */
    String[] value();
}
