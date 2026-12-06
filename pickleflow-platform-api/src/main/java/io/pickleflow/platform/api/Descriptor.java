package io.pickleflow.platform.api;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * What a node is, as written in the feature file.
 *
 * @param id       unique within the tree and stable across builds, non-blank, such as
 *                 {@code features/checkout.feature:406}: the feature file's path from its source root, then the line
 * @param kind     which element of the feature file the node stands for
 * @param name     the element's name as written, before placeholders and expressions of the project's
 *                 {@link io.pickleflow.gherkin.model.ValueSyntax ValueSyntax} ({@code ${...}} and {@code #{...}} by
 *                 default) are resolved
 * @param scope    the name of the {@link io.pickleflow.injection.api.Lifetime} scope the node opens, or {@code null}
 *                 when it opens none
 * @param uri      the feature file the node was read from, or {@code null} for nodes no file declares, such as the run
 * @param location where in that file the element starts
 * @param tags     the element's effective tags, inherited ones included
 * @since 0.1.0
 */
public record Descriptor(String id, Kind kind, String name, @Nullable String scope, @Nullable URI uri,
                         Location location, List<Tag> tags) {

    /**
     * Which element of the feature file a node stands for.
     *
     * @since 0.1.0
     */
    public enum Kind {
        /** The whole run. */
        RUN,
        /** A {@code Feature}. */
        FEATURE,
        /** A {@code Rule}. */
        RULE,
        /** A {@code Scenario Outline}. */
        OUTLINE,
        /** One {@code Examples} table of an outline. */
        EXAMPLES,
        /** A {@code Scenario}, or one row of an outline's examples. */
        SCENARIO,
        /** A step, a {@code Background} step included. */
        STEP
    }

    /**
     * Validates and copies the descriptor.
     *
     * @throws NullPointerException     if a required component or a tag is {@code null}
     * @throws IllegalArgumentException if {@code id} or a non-null {@code scope} is blank
     */
    public Descriptor {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("a node needs an id");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(name, "name");
        if (scope != null && scope.isBlank()) {
            throw new IllegalArgumentException("node '" + id + "' has a blank scope");
        }
        Objects.requireNonNull(location, "location");
        tags = List.copyOf(tags);
    }
}
