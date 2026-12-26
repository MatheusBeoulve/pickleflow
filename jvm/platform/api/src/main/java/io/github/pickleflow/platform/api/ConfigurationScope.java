package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;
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

    /** @return the scope's lifetime: the one it {@linkplain #runIn(Lifetime) runs in}, once a configurer gave one */
    Lifetime lifetime();

    /** @return how the proceeded scope last ended, or {@code null} before it ran */
    @Nullable Status status();

    /**
     * @return what ended the proceeded scope when it did not pass, the failure or {@link PendingException} it threw, or
     *         {@code null} when it passed or before it ran; a configurer reads it with {@link #status()} once the scope
     *         ran, as in what it hands {@link Lifetime#onClose(AutoCloseable)}
     * @since 0.1.0
     */
    @Nullable Throwable failure();

    /**
     * Hands {@code resource} to the run, to close when the run ends, as {@link Execution#onRunEnd(AutoCloseable)}
     * does: what the configurer keeps for later scopes, such as cached framework contexts, is released then.
     *
     * @param resource the resource to close when the run ends
     * @throws NullPointerException if {@code resource} is {@code null}
     * @since 0.1.0
     */
    void onRunEnd(AutoCloseable resource);

    /**
     * Runs the rest of this scope in {@code lifetime}: the configurers after this one, the scope's arounds, actions and
     * children see it as the scope's lifetime, {@link #lifetime()} included. It is a framework's context for the scope,
     * which falls back to the scope's own lifetime for what the run gave.
     *
     * <p>The engine enters {@code lifetime} before the scope proceeds and exits it when the attempt unwinds. It closes
     * with the scope's own lifetime, as what is handed to that lifetime's {@link Lifetime#onClose(AutoCloseable)}
     * does, from the moment of this call: a configurer failing afterwards leaves it to close there. A configurer gives a
     * scope one such lifetime: its context comes from one framework.</p>
     *
     * @param lifetime the lifetime the rest of the scope runs in
     * @throws IllegalStateException if this configurer already gave the scope one, or if called after
     *                               {@link Configurer#configure(ConfigurationScope)} returns
     * @throws NullPointerException  if {@code lifetime} is {@code null}
     * @since 0.1.0
     */
    void runIn(Lifetime lifetime);
}
