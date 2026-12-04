package io.pickleflow.platform.api;

/**
 * Wraps the run of a node: a tag policy from outside ({@link Node#policies()}), or a glue hook from inside the node's
 * lifetime ({@link Node#arounds()}). It decides when, how often or whether the node proceeds; returning without
 * proceeding skips it.
 */
@FunctionalInterface
public interface Middleware {

    /**
     * @param execution the wrapped run
     * @throws Throwable when the run fails, or the middleware does
     */
    void execute(Execution execution) throws Throwable;
}
