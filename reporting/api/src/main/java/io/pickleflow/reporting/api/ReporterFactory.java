package io.pickleflow.reporting.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.platform.api.EventListener;

import java.util.Optional;

/**
 * Factory discovered via {@link java.util.ServiceLoader} to create optional PickleFlow run reporters.
 */
public interface ReporterFactory {

    /**
     * Returns the unique identifier of this reporter (for example {@code console} or {@code junit-xml}).
     *
     * @return reporter identifier
     */
    String id();

    /**
     * Creates an {@link EventListener} when enabled by {@code configuration}.
     *
     * @param configuration active run configuration
     * @return configured reporter listener, or empty if disabled
     */
    Optional<EventListener> create(Configuration configuration);
}
