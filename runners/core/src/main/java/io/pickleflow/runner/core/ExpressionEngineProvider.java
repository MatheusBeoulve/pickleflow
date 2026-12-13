package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;

/**
 * {@link java.util.ServiceLoader} provider supplying the {@link ExpressionEngine} for a PickleFlow run.
 *
 * <p>When multiple providers are on the classpath, the one with the highest {@link #priority()} is chosen.</p>
 */
public interface ExpressionEngineProvider {

    /**
     * Short provider name used for explicit engine selection (for example {@code "spel"} or {@code "cel"}).
     *
     * @return provider name
     */
    default String name() {
        return getClass().getSimpleName();
    }

    /**
     * Selection priority; higher values override lower values (standalone defaults use {@code 0}).
     *
     * @return provider priority
     */
    default int priority() {
        return 0;
    }

    /**
     * Creates an {@link ExpressionEngine} configured for a run.
     *
     * @param configuration active run configuration
     * @param loader        class loader for discovery
     * @return expression engine
     */
    ExpressionEngine create(Configuration configuration, ClassLoader loader);
}
