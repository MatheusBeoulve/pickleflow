package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs the annotated method around Gherkin-backed suites, features, custom groups, worker lanes, scenarios, or steps
 * (as a {@link io.pickleflow.platform.api.Middleware} at that level), optionally scoped via {@link Where} or
 * {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations.
 *
 * <p>Annotated methods must be non-private, non-static instance methods resolved through
 * {@link io.pickleflow.injection.api.ObjectFactory} at their declared scope.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(Around.List.class)
public @interface Around {

    /** Execution level the annotated method wraps. */
    enum Scope {
        /** Wraps the entire suite execution across its features and scenarios. */
        SUITE,
        /** Wraps each individual feature execution. */
        FEATURE,
        /** Wraps a custom {@link Group} execution. */
        GROUP,
        /**
         * Wraps each worker lane via
         * {@link io.pickleflow.platform.api.Suite#aroundWorker(int, io.pickleflow.platform.api.Middleware)}.
         */
        WORKER,
        /** Wraps each individual scenario suite execution. */
        SCENARIO,
        /** Wraps each individual step execution within a scenario. */
        STEP
    }

    /**
     * @return execution level wrapped by the annotated method
     */
    Scope scope() default Scope.STEP;

    /**
     * Ordering priority among the methods wrapping the same level (lower runs outermost).
     *
     * @return order
     */
    int order() default 0;

    /** Container annotation for repeated {@link Around} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared {@link Around} bindings
         */
        Around[] value();
    }
}
