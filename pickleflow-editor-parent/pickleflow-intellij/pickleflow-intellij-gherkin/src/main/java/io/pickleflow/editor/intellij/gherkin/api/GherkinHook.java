package io.pickleflow.editor.intellij.gherkin.api;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Glue that wraps each run of the features, rules or scenarios it selects: a hook the feature can be run with. The
 * feature's own nodes say which of them it wraps; the glue says what kind of node and what selects them.
 *
 * @param id    identifies it to {@link GherkinGlueSnapshot#hookResolver()}
 * @param wraps the kind of node whose every run it wraps, as its glue's scope names it
 * @param order its order among the hooks wrapping one node, lower outermost
 * @param where the query expression selecting the nodes it wraps, {@code ""} for every node of its kind
 * @param label what names it to a person, such as {@code DatabaseHooks.inTransaction}
 */
public record GherkinHook(@NotNull String id,
                          @NotNull Wraps wraps,
                          int order,
                          @NotNull String where,
                          @NotNull String label) {

    /** The kinds of node a hook can wrap: a feature's run, a rule's, or a scenario's (each row of an outline's). */
    public enum Wraps { FEATURE, RULE, SCENARIO }

    public GherkinHook {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(wraps, "wraps");
        Objects.requireNonNull(where, "where");
        Objects.requireNonNull(label, "label");
    }
}
