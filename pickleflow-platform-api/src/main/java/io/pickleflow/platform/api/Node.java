package io.pickleflow.platform.api;

/**
 * A named node of an executable specification tree: a {@link Suite}, down to a one-action leaf.
 */
public interface Node extends Invocation {

    /**
     * @return human-readable display name of this node
     */
    String name();

    /**
     * Executes this node as a terminal run: opens and closes its scoped resources, catches execution failures, and
     * returns the terminal outcome {@link Status}.
     *
     * @param context active execution context
     * @return terminal outcome status ({@link Status#PASSED}, {@link Status#FAILED}, {@link Status#SKIPPED}, or
     *         {@link Status#PENDING})
     */
    Status run(Context context);
}
