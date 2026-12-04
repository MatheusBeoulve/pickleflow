package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a glue method converting a step's {@link io.pickleflow.gherkin.model.DataTable DataTable} into its return type:
 * it takes the DataTable and is called for every step whose bound method takes that type as its trailing argument,
 * {@link Transpose transposed} first when that parameter says so. Two methods converting into one type are an error.
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DataTableType {
}
