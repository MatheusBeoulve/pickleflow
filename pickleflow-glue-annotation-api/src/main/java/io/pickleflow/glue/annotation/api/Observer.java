package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Subscribes the annotated method to the run's events assignable to its parameter type. Listeners observe the whole
 * run; {@link Where} does not apply, and a listener interested in some scenarios reads them from the event.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(Observer.List.class)
public @interface Observer {

    /**
     * Listener ordering priority when multiple subscribers listen to the same event type (lower runs first).
     *
     * @return subscriber order
     */
    int order() default 0;

    /** Container annotation for repeated {@link Observer} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared event subscriptions
         */
        Observer[] value();
    }
}
