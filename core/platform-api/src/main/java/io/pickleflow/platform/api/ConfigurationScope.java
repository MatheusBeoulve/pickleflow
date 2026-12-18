package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

/**
 * The read-only view of a scope that a {@link Configurer} configures.
 *
 * @since 0.1.0
 */
public interface ConfigurationScope {

    /** @return the node whose lifetime this scope opened */
    Node node();

    /** @return the scope's lifetime */
    Lifetime lifetime();

    /** @return the resolver bound to the node, or {@code null} when none is available */
    default @Nullable Resolver resolver() {
        return null;
    }

    /** @return the attempt number of the scope, counting from 1 */
    int attempt();

    /** @return how the proceeded scope last ended, or {@code null} before it ran */
    default @Nullable Status status() {
        return null;
    }

    /**
     * Exposes {@code execution} without its {@link Execution#proceed() proceed()} control.
     *
     * @param execution an execution
     * @return a read-only configuration scope
     */
    static ConfigurationScope of(Execution execution) {
        return new ConfigurationScope() {
            @Override
            public Node node() {
                return execution.node();
            }

            @Override
            public Lifetime lifetime() {
                return execution.lifetime();
            }

            @Override
            public @Nullable Resolver resolver() {
                return execution.resolver();
            }

            @Override
            public int attempt() {
                return execution.attempt();
            }

            @Override
            public @Nullable Status status() {
                return execution.status();
            }
        };
    }
}
