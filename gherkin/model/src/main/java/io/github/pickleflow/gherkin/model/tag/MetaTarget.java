package io.github.pickleflow.gherkin.model.tag;

import java.util.Set;

/**
 * Structural AST elements in a Gherkin or Extended Gherkin specification that a
 * {@code @Meta} tag can be placed upon.
 *
 * @author PickleFlow
 * @since 0.1.0
 */
public enum MetaTarget {
    /** Target applied to a {@code Feature:} block. */
    FEATURE,
    /** Target applied to a {@code Rule:} block. */
    RULE,
    /** Target applied to a {@code Scenario:} or {@code Scenario Outline:} block. */
    SCENARIO,
    /** Target applied to an {@code Examples:} table block. */
    EXAMPLES;

    /** Every target. */
    public static final Set<MetaTarget> ALL = Set.of(values());
}
