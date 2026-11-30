package io.pickleflow.processor.api;

import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Invocation;

/** An {@link Around} method applied to one node of a feature: a middleware that also sees where it runs. */
@FunctionalInterface
public interface Hook {

    /**
     * @param context the node's context
     * @param node    the node it wraps
     * @param next    runs the node
     * @throws Throwable when the hook or the node fails
     */
    void run(Context context, GherkinNode node, Invocation next) throws Throwable;
}
