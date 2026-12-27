package io.github.pickleflow.platform.api;

import java.util.List;

/**
 * A node of the execution tree, which mirrors a feature file: run, feature, rule, outline, examples, scenario, step.
 *
 * <p>Running a node:</p>
 * <ol>
 *   <li>When it declares {@link #constraints()} and no ancestor took any, take them together with those of all its
 *       descendants, at once and in an order that is the same for every node: one {@link Lock} per resource, for
 *       {@link Lock.Access#WRITE WRITE} if any of them writes it, else for {@link Lock.Access#READ READ}, and one
 *       {@link Permit} per pool. Its descendants take none. When what it took is only {@code READ} locks, the
 *       containers in its subtree run their children as their {@link Container#parallelism() parallelism} says, the
 *       readers sharing the locks; otherwise (a {@code WRITE} lock or a permit) they run them one after another,
 *       whatever their parallelism. So a node never waits for a constraint while an ancestor holds one, and no two
 *       nodes wait for each other.</li>
 *   <li>Run its {@link #policies()}, outermost first, in the parent's lifetime, or for the root the one given to
 *       {@link Engine#run}. A policy decides when, whether and how many times the node runs: each
 *       {@link Execution#proceed()} it calls starts a new attempt, and returning without proceeding ends the node
 *       {@link Status#SKIPPED} with no attempt. A node whose policies throw ends as the engine classifies what they
 *       threw: {@link Status#PENDING} for a {@link PendingException}, else as the first {@link FailureClassifier}
 *       tells, else {@link Status#FAILED}; an attempt or around that throws ends so too. One whose policies return
 *       after an attempt ends as its last attempt did, or {@link Status#PASSED} when that attempt failed or was
 *       pending: a policy returning normally has dealt with it.</li>
 *   <li>For each attempt: publish {@link Started}; open a lifetime of the {@link Descriptor#scope() scope}, when the
 *       node has one, from the enclosing lifetime; run its {@link #arounds()}, outermost first, in that lifetime (or
 *       the nearest enclosing one when the node opens none), around its children or {@link Leaf#action() action},
 *       publishing {@link AroundStarted} before each and {@link AroundFinished} after;
 *       close the lifetime it opened; publish {@link Finished}. An around proceeds at most once, a second
 *       {@link Execution#proceed()} throwing {@link IllegalStateException}; returning without proceeding ends the
 *       attempt {@link Status#SKIPPED}, its children {@link Status#SKIPPED} with no attempt.</li>
 *   <li>Publish {@link Completed} once, with how the node ended after its policies, then release its
 *       {@link #constraints()}. A node that never started, because a policy or an around did not proceed, a sibling
 *       stopped it, or the run was interrupted, gets this event alone, as do the nodes in it.</li>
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
    List<Policy> policies();

    /**
     * @return what wraps the node's children or action from inside its lifetime, outermost first (glue hooks, tag
     *         configurers)
     */
    List<Around> arounds();

    /**
     * @return what must be held before the node starts, and stays held across its attempts
     */
    List<Constraint> constraints();
}
