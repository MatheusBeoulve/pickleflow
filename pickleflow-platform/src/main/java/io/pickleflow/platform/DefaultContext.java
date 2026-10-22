package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.EventPublisher;

import java.util.Objects;

/**
 * Immutable default {@link Context} record for group, worker, and child executions.
 *
 * @param name          active group or action name
 * @param configuration run configuration
 * @param objects       scoped object factory
 * @param expressions   expression engine
 * @param events        event publisher
 */
public record DefaultContext(
        String name,
        Configuration configuration,
        ObjectFactory objects,
        ExpressionEngine expressions,
        EventPublisher events
) implements Context {

    public DefaultContext {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(expressions, "expressions");
        Objects.requireNonNull(events, "events");
    }

    /**
     * Returns a copy of this context with {@code nextConfiguration}.
     *
     * @param nextConfiguration updated configuration
     * @return context with updated configuration
     */
    public DefaultContext withConfiguration(Configuration nextConfiguration) {
        return new DefaultContext(name, nextConfiguration, objects, expressions, events);
    }

    /**
     * Returns a copy of this context with {@code nextName}.
     *
     * @param nextName child display name
     * @return context with updated name
     */
    public DefaultContext withName(String nextName) {
        return new DefaultContext(nextName, configuration, objects, expressions, events);
    }

    /**
     * Returns a copy of this context with {@code nextName} and {@code nextObjects}.
     *
     * @param nextName    scope display name
     * @param nextObjects scoped object factory
     * @return context with updated name and scope
     */
    public DefaultContext withScope(String nextName, ObjectFactory nextObjects) {
        return new DefaultContext(nextName, configuration, nextObjects, expressions, events);
    }
}
