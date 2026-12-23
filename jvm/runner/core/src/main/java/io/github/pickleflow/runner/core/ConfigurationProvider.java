package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;

import java.util.Map;

/**
 * {@link java.util.ServiceLoader} provider supplying the {@link Configuration} for a PickleFlow run.
 *
 * <p>When multiple providers are on the classpath, the one with the highest {@link #priority()} is chosen.</p>
 */
public interface ConfigurationProvider {

    /**
     * Selection priority; higher values override lower values (standalone defaults use {@code 0}).
     *
     * @return provider priority
     */
    default int priority() {
        return 0;
    }

    /**
     * Creates a {@link Configuration} using {@code loader} and highest-precedence {@code overrides}.
     *
     * @param loader    class loader for resource discovery
     * @param overrides explicit configuration overrides
     * @return resolved configuration
     */
    Configuration create(ClassLoader loader, Map<String, String> overrides);
}
