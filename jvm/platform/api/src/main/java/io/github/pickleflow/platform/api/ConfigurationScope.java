package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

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

    /** @return the attempt number of the scope, counting from 1 */
    int attempt();

    /** @return how the proceeded scope last ended, or {@code null} before it ran */
    @Nullable Status status();

    /**
     * Replaces the {@link Lifetime} seen by subsequent configurers, arounds, actions, and children of this scope for
     * the remainder of the current attempt.
     *
     * <p>The engine calls {@link Lifetime#enter()} on {@code replacement} before proceeding and exits it when the
     * attempt unwinds. Replacing a lifetime does not automatically close it; register cleanup on the original
     * {@link #lifetime()}'s {@link Lifetime#onClose(AutoCloseable)} if the replacement owns resources that must be
     * closed when the scope ends.</p>
     *
     * @param replacement the lifetime to proceed with
     * @throws UnsupportedOperationException if this scope does not support replacing its lifetime
     * @throws IllegalStateException         if called after {@link Configurer#configure(ConfigurationScope)} returns
     * @throws NullPointerException          if {@code replacement} is {@code null}
     * @since 0.1.0
     */
    default void replaceLifetime(Lifetime replacement) {
        Objects.requireNonNull(replacement, "replacement");
        throw new UnsupportedOperationException("This configuration scope does not support replacing its lifetime");
    }
}
