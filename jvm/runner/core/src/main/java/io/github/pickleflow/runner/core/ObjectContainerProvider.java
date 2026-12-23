package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.ObjectContainer;

/**
 * {@link java.util.ServiceLoader} provider supplying the {@link ObjectContainer} for a PickleFlow run.
 *
 * <p>When multiple providers are on the classpath, the one with the highest {@link #priority()} is chosen.</p>
 */
public interface ObjectContainerProvider {

    /**
     * Selection priority; higher values override lower values (standalone defaults use {@code 0}).
     *
     * @return provider priority
     */
    default int priority() {
        return 0;
    }

    /**
     * Creates an {@link ObjectContainer} configured for a run.
     *
     * @param configuration active run configuration
     * @param loader        class loader for discovery
     * @return object container
     */
    ObjectContainer create(Configuration configuration, ClassLoader loader);
}
