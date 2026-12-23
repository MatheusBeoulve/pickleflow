package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Subscribes the annotated method, which takes one parameter, to the run's events assignable to that parameter's
 * type. Listeners observe the whole run; {@link Where} does not apply, and a listener interested in some scenarios
 * reads them from the event. The glue object it runs on is the run's own, of the outermost scope.
 *
 * <pre>{@code
 * @Observer
 * void onFinished(... event) { ... }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Observer {

    /**
     * Listener ordering priority when multiple subscribers listen to the same event type (lower runs first).
     *
     * @return subscriber order
     */
    int order() default 0;
}
