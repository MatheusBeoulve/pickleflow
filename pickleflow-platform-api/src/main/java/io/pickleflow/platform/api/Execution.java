package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;

/** The run of a node, as a {@link Middleware} sees it. */
public interface Execution {

    /**
     * @return the node being run
     */
    Node node();

    /**
     * @return the lifetime the middleware runs in: the parent's for a policy, the node's own for an around
     */
    Lifetime lifetime();

    /**
     * @return which attempt this is, from {@code 1}; a policy proceeding again starts the next one
     */
    int attempt();

    /**
     * Runs what the middleware wraps: the next middleware, or the node itself. A policy may call it again to run the
     * node again in a new lifetime.
     *
     * @throws Throwable when what it wraps fails
     */
    void proceed() throws Throwable;
}
