package io.github.pickleflow.interchange.events;

/**
 * What a node of a run's tree is.
 *
 * @since 0.1.0
 */
public enum Kind {
    /** The run itself, the root of the tree. */
    RUN,
    /** A feature file. */
    FEATURE,
    /** A rule of a feature. */
    RULE,
    /** A scenario outline, holding its examples. */
    OUTLINE,
    /** An examples table of an outline, holding a scenario per row. */
    EXAMPLES,
    /** A scenario, or a row of an examples table. */
    SCENARIO,
    /** A step. */
    STEP
}
