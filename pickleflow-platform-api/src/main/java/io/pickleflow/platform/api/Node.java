package io.pickleflow.platform.api;

import java.util.List;

/**
 * A node of the execution tree, which mirrors a feature file: run, feature, rule, outline, examples, scenario, step.
 * Running a node acquires its {@link #constraints()}, runs its {@link #policies()} from outside, opens the
 * {@link io.pickleflow.injection.api.Lifetime} of its {@link Descriptor#scope()}, and runs its {@link #arounds()}
 * inside that lifetime around its children or action. Each time a policy proceeds, the node runs again in a new
 * lifetime: a new attempt.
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
