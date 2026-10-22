package io.pickleflow.processor.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Registers a compile-time {@link io.pickleflow.platform.api.Middleware} method on Gherkin-backed suites, features,
 * custom groups, worker lanes, scenarios, or steps, optionally scoped via {@link Where} or
 * {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations.
 *
 * <p>Annotated methods must be non-private, non-static instance methods resolved through
 * {@link io.pickleflow.injection.api.ObjectFactory} at their declared scope.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(Middleware.List.class)
public @interface Middleware {

    /** Execution level where this middleware applies. */
    enum Scope {
        /** Wraps the entire suite execution across its features and scenarios. */
        SUITE,
        /** Wraps each individual feature execution. */
        FEATURE,
        /** Wraps a custom {@link Group} execution. */
        GROUP,
        /** Wraps each worker lane via {@link io.pickleflow.platform.api.Suite#aroundWorker(int, io.pickleflow.platform.api.Middleware)}. */
        WORKER,
        /** Wraps each individual scenario suite execution. */
        SCENARIO,
        /** Wraps each individual step execution within a scenario. */
        STEP
    }

    /**
     * @return execution level wrapped by this middleware
     */
    Scope scope() default Scope.STEP;

    /**
     * Middleware ordering priority (lower runs outermost).
     *
     * @return middleware order
     */
    int order() default 0;

    /** Container annotation for repeated {@link Middleware} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared middleware bindings
         */
        Middleware[] value();
    }
}
