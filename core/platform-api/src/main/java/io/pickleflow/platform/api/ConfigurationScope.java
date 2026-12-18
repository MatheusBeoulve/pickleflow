package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

/**
 * The read-only view of a scope that a {@link Configurer} configures: its {@link Execution} without
 * {@link Execution#proceed() proceed()}, which the engine calls once the configurer returns.
 *
 * @since 0.1.0
 */
public interface ConfigurationScope {

    /** @return the node whose lifetime this scope opened */
    Node node();

    /** @return the scope's lifetime */
    Lifetime lifetime();

    /** @return the resolver bound to the node, or {@code null} when none is available */
    @Nullable Resolver resolver();

    /** @return the attempt number of the scope, counting from 1 */
    int attempt();

    /** @return how the proceeded scope last ended, or {@code null} before it ran */
    @Nullable Status status();
}
