package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.EventListener;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * {@link java.util.ServiceLoader} provider contributing runtime run-scoped observers to a PickleFlow run.
 *
 * <p>Providers are ordered by {@link #order()} (lower runs first). Returned observer factories receive the
 * run's {@link Lifetime} once it opens and may return {@code null} to opt out. Any returned {@link EventListener}
 * implementing {@link AutoCloseable} is closed in reverse order after the run finishes, before the run lifetime
 * closes.</p>
 */
public interface ObserverProvider {

    /**
     * Ordering priority when multiple providers are discovered (lower runs first).
     *
     * @return provider order
     */
    default int order() {
        return 0;
    }

    /**
     * Returns observer factories to attach to a run configured by {@code configuration}.
     *
     * @param configuration active run configuration
     * @param loader        class loader used for service discovery
     * @return list of run-scoped observer factories
     */
    List<Function<Lifetime, @Nullable EventListener>> observers(Configuration configuration, ClassLoader loader);
}
