package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Subscribes a method at compile time to {@link io.pickleflow.platform.api.Event}s matching its parameter type,
 * optionally scoped via {@link Where} or {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(OnEvent.List.class)
public @interface OnEvent {

    /**
     * Listener ordering priority when multiple subscribers listen to the same event type (lower runs first).
     *
     * @return subscriber order
     */
    int order() default 0;

    /** Container annotation for repeated {@link OnEvent} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared event subscriptions
         */
        OnEvent[] value();
    }
}
