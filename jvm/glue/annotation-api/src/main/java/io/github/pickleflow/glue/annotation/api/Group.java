package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a {@link io.github.pickleflow.gherkin.annotation.api.Meta @Meta} tag annotation an execution group (such as a
 * browser pool): the elements carrying the tag share a limited pool, named by {@link #value()} or else by the tag's
 * {@code value} attribute (or else the tag's name). The element carrying the tag (feature, rule, scenario outline,
 * examples or scenario) holds one of the pool's {@link io.github.pickleflow.platform.api.Permit permits} while it runs;
 * how parallel the run is stays a configuration choice, the group only limits it.
 *
 * <pre>{@code
 * @Meta
 * @Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 4)
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface Browser {
 * }
 * }</pre>
 *
 * <p>The element holding the permit also takes the constraints of everything in it, which then runs one at a time:
 * {@code @Browser} on a feature runs its scenarios one after another, each in the feature's permit, so a group is
 * usually written on scenarios. The pool's name is read at compile time, so the tag's {@code value} it may come from
 * must be written as a constant; and every {@code @Group} naming one pool must give it the same size.</p>
 *
 * @since 0.1.0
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
