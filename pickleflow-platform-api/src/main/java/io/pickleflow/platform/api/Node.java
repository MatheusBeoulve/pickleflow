package io.pickleflow.platform.api;

import java.util.List;

/**
 * A node of the execution tree, which mirrors a feature file: run, feature, rule, outline, examples, scenario, step.
 *
 * <p>Running a node:</p>
 * <ol>
 *   <li>Take its {@link #constraints()}, in an order that is the same for every node, so no two nodes wait for each
 *       other. What an ancestor holds, its whole subtree holds: a {@link Permit} of a pool an ancestor holds a permit
 *       of, and a {@link Lock} on a resource an ancestor holds for {@link Lock.Access#WRITE WRITE}, or for
 *       {@link Lock.Access#READ READ} when the node only reads it, are held already, and nodes of that subtree
 *       declaring them are not kept apart from each other. A {@code WRITE} lock on a resource an ancestor holds for
 *       {@code READ} cannot be taken: the node ends {@link Status#FAILED} without an attempt.</li>
 *   <li>Run its {@link #policies()}, outermost first, in the parent's lifetime, or for the root the one given to
 *       {@link Engine#run}. A policy decides when, whether and how many times the node runs: each
 *       {@link Execution#proceed()} it calls starts a new attempt, and returning without proceeding ends the node
 *       {@link Status#SKIPPED} with no attempt.</li>
 *   <li>For each attempt: publish {@link Started}; open a lifetime of the {@link Descriptor#scope() scope}, when the
 *       node has one, from the enclosing lifetime; run its {@link #arounds()}, outermost first, in that lifetime (or
 *       the nearest enclosing one when the node opens none), around its children or {@link Leaf#action() action};
 *       close the lifetime it opened; publish {@link Finished}. An around proceeds at most once, a second
 *       {@link Execution#proceed()} throwing {@link IllegalStateException}; returning without proceeding ends the
 *       attempt {@link Status#SKIPPED}, its children {@link Status#SKIPPED} with no attempt.</li>
 *   <li>Publish {@link Completed} once, with how the node ended after its policies, then release its
 *       {@link #constraints()}. A node that never started, because a constraint could not be taken, a policy did not
 *       proceed or a sibling stopped it, gets this event alone.</li>
 * </ol>
 *
 * @since 0.1.0
 */
public sealed interface Node permits Container, Leaf {

    /**
     * @return what the node is, as written in the feature file
     */
    Descriptor descriptor();

    /**
     * @return what wraps the node from outside, outermost first, in the parent's lifetime (tag policies)
     */
    List<Middleware> policies();

    /**
     * @return what wraps the node's children or action from inside its lifetime, outermost first (glue hooks)
     */
    List<Middleware> arounds();

    /**
     * @return what must be held before the node starts, and stays held across its attempts
     */
    List<Constraint> constraints();
}
