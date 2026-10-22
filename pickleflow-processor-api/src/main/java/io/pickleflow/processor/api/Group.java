package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares an execution group and its concurrency {@link Strategy} on a specification type or method, or
 * meta-annotates a {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotation for dynamic grouping (such as
 * resource locks or browser pools).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
public @interface Group {

    /** Concurrency strategy used when executing children inside this group. */
    enum Strategy {
        /** Executes children sequentially in declaration order. */
        SERIAL,
        /** Allows direct children to execute concurrently. */
        PARALLEL,
        /** Runs up to {@link #concurrency()} concurrent workers pulling children from a shared queue. */
        POOL
    }

    /**
     * @return explicit group name, or empty to derive the name from the annotated element or tag value
     */
    String value() default "";

    /**
     * @return concurrency strategy for this group
     */
    Strategy strategy() default Strategy.SERIAL;

    /**
     * Maximum concurrent worker lanes when {@link #strategy()} is {@link Strategy#POOL}. A non-positive value defers
     * to the runtime or configuration default.
     *
     * @return worker concurrency limit, or {@code 0} for runtime default
     */
    int concurrency() default 0;
}
