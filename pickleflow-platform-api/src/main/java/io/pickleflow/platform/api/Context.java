package io.pickleflow.platform.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.ObjectFactory;

/**
 * Execution context passed to {@link Invocation}s during a {@link Suite} or {@link TestNode} run.
 */
public interface Context {

    /**
     * @return active suite, test node, or action name
     */
    String name();

    /**
     * @return read-only run configuration
     */
    Configuration configuration();

    /**
     * @return scoped dependency-injection container for the active execution
     */
    ObjectFactory objects();

    /**
     * @return expression evaluator for dynamic expressions
     */
    ExpressionEngine expressions();

    /**
     * @return event publisher for emitting telemetry or domain events
     */
    EventPublisher events();
}
