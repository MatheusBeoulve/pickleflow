package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotation an execution group (such as a browser pool):
 * the elements carrying the tag share a limited pool, named by {@link #value()} or else by the tag's {@code value}
 * attribute (or else the tag's name). The element carrying the tag holds one of the pool's
 * {@link io.pickleflow.platform.api.Permit permits} while it runs; how parallel the run is stays a configuration
 * choice, the group only limits it.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.ANNOTATION_TYPE)
public @interface Group {

    /** How many members of the group may run at once. */
    enum Strategy {
        /** One at a time: a pool of one permit. */
        SERIAL,
        /** No limit: the group constrains nothing. */
        PARALLEL,
        /** At most {@link #concurrency()} at once. */
        POOL
    }

    /**
     * @return explicit group name, or empty to take it from the tag's value
     */
    String value() default "";

    /**
     * @return how many members may run at once
     */
    Strategy strategy() default Strategy.SERIAL;

    /**
     * @return the pool's size when {@link #strategy()} is {@link Strategy#POOL}, positive
     */
    int concurrency() default 0;
}
