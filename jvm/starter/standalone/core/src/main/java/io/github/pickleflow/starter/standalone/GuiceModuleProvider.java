package io.github.pickleflow.starter.standalone;

import com.google.inject.Module;
import io.github.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

/**
 * {@link java.util.ServiceLoader} SPI for supplying configuration-aware, ordered Guice {@link Module}s to
 * {@link StandaloneObjectContainerProvider}.
 */
@FunctionalInterface
public interface GuiceModuleProvider {

    /**
     * Ordering priority when multiple providers are discovered (lower runs first).
     *
     * @return provider order
     */
    default int order() {
        return 0;
    }

    /**
     * Creates a Guice {@link Module} for the active {@code configuration}, or {@code null} to opt out for this run.
     *
     * @param configuration active run configuration
     * @param loader        class loader used for discovery
     * @return Guice module or {@code null}
     */
    @Nullable Module create(Configuration configuration, ClassLoader loader);
}
