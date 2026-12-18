package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.NoSuchElementException;

/**
 * The run of a node, as a {@link Middleware} sees it.
 *
 * @since 0.1.0
 */
public interface Execution {

    /**
     * @return the node being run
     */
    Node node();

    /**
     * @return the lifetime the middleware runs in: for a policy, the parent's, or for the root the one given to
     *         {@link Engine#run}; for an around, the node's own, or the nearest enclosing one when the node opens none
     */
    Lifetime lifetime();

    /**
     * Returns a resolver bound to this node, for reading the node's own name, tags and steps with the elements
     * around it. For a policy this is the resolver the node's lifetime would receive, before that lifetime opens.
     *
     * @return the node-bound resolver, or {@code null} when the execution carries none
     */
    @SuppressWarnings("resource") // borrowed from the lifetime, not opened here
    default @Nullable Resolver resolver() {
        try {
            return lifetime().getInstance(Resolver.class);
        } catch (NoSuchElementException e) {
            return null;
        }
    }

    /**
     * @return for an around, the attempt it wraps; for a policy, the one its next {@link #proceed()} starts, that is
     *         the node's attempts started so far plus one; attempts count from {@code 1}
     */
    int attempt();

    /**
     * @return how what {@link #proceed()} wrapped most recently ended, or {@code null} before it ran or for a policy
     */
    default @Nullable Status status() {
        return null;
    }

    /**
     * Runs what the middleware wraps: the next middleware, or the node itself; {@link Node} says how many times a
     * policy and an around may call it.
     *
     * @throws IllegalStateException if an around calls it a second time
     * @throws Throwable             the failure or {@link PendingException} that ended what it wraps, a stopping
     *                               child's included (see {@link OnChildFailure#STOP})
     */
    void proceed() throws Throwable;
}
