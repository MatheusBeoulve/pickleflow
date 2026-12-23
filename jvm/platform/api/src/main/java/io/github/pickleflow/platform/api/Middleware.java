package io.github.pickleflow.platform.api;

/**
 * Wraps the run of a node: a tag policy from outside ({@link Node#policies()}), or a glue hook from inside the node's
 * lifetime ({@link Around}, in {@link Node#arounds()}). {@link Node} says when each runs, and what returning without
 * proceeding does.
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface Middleware {

    /**
     * @param execution the wrapped run
     * @throws Throwable when the run fails, or the middleware does
     */
    void execute(Execution execution) throws Throwable;
}
