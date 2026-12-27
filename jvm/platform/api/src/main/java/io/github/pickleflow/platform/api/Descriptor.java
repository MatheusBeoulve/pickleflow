package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * What a node is, as written in the feature file.
 *
 * <p>The engine adds the descriptor of the node opening a lifetime to it, and to a lifetime a configurer replaces it
 * with ({@link io.github.pickleflow.injection.api.Lifetime#addInstance}), as it adds its {@link Publisher}: what runs in
 * a lifetime gets from it what it runs in, such as an around of a step, which opens none, its scenario.</p>
 *
 * @param id       unique within the tree and stable across builds, non-blank, such as
 *                 {@code features/checkout.feature:406}: the feature file's path from its source root, then the line
 * @param kind     which element of the feature file the node stands for
 * @param name     the element's name as written
 * @param scope    the name of the {@link io.github.pickleflow.injection.api.Lifetime} scope the node opens, or {@code null}
 *                 when it opens none
 * @param uri      the feature file the node was read from, or {@code null} for nodes no file declares, such as the run
 * @param location where in that file the element starts
 * @param tags     the element's effective tags, inherited ones included
 * @param source   how the feature file writes the element, as far as known
 * @param match    for a step a definition matches, the definition and what its captures took; else {@code null}
 * @since 0.1.0
 */
public record Descriptor(String id, Kind kind, String name, @Nullable String scope, @Nullable URI uri,
                         Location location, List<Tag> tags, Source source, @Nullable Match match) {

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
        Objects.requireNonNull(source, "source");
    }

    /**
     * A descriptor of an element whose writing is not known, no definition matching it.
     *
     * @param id       see the component
     * @param kind     see the component
     * @param name     see the component
     * @param scope    see the component
     * @param uri      see the component
     * @param location see the component
     * @param tags     see the component
     */
    public Descriptor(String id, Kind kind, String name, @Nullable String scope, @Nullable URI uri, Location location,
                      List<Tag> tags) {
        this(id, kind, name, scope, uri, location, tags, Source.NONE, null);
    }

    /**
     * How the feature file writes an element, beyond its name, place and tags.
     *
     * @param keyword        its keyword as written, such as {@code Cenário} or {@code Given}, without the colon; empty
     *                       when not known
     * @param description    the description lines under its header, as written; empty for none
     * @param tags           its own tags as written, inherited ones left out
     * @param docString      a step's DocString, or {@code null}
     * @param dataTable      a step's table, or {@code null}
     * @param backgroundStep whether a step is a background's, run in the scenario before its own
     * @param background     the background header declared on a {@link Kind#FEATURE} or {@link Kind#RULE}, or
     *                       {@code null}
     * @since 0.1.0
     */
    public record Source(String keyword, String description, List<Tag> tags, @Nullable DocString docString,
                         @Nullable DataTable dataTable, boolean backgroundStep, @Nullable Heading background) {

        /** What is known of an element whose writing is not. */
        public static final Source NONE = new Source("", "", List.of(), null, null, false, null);

        /**
         * @throws NullPointerException if a component but the DocString, table or background is {@code null}
         */
        public Source {
            Objects.requireNonNull(keyword, "keyword");
            Objects.requireNonNull(description, "description");
            tags = List.copyOf(tags);
        }
    }

    /**
     * The header of a background.
     *
     * @param keyword     its keyword as written, such as {@code Background}
     * @param name        its name; empty for none
     * @param description its description; empty for none
     * @param line        the line its keyword is on, from 1
     * @since 0.1.0
     */
    public record Heading(String keyword, String name, String description, int line) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Heading {
            Objects.requireNonNull(keyword, "keyword");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * The definition a step runs, and what its captures took of the step's text.
     *
     * @param location  the definition, as its host names it, such as {@code com.acme.CartSteps.add(int)} on the JVM
     * @param arguments its captures, in the pattern's order
     * @since 0.1.0
     */
    public record Match(String location, List<Argument> arguments) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Match {
            Objects.requireNonNull(location, "location");
            arguments = List.copyOf(arguments);
        }
    }

    /**
     * What a capture took of a step's text.
     *
     * @param value  the text it took, or {@code null} for an optional group that took nothing
     * @param offset where that text starts in the step's text, from 0; for one that took nothing, where it would
     * @since 0.1.0
     */
    public record Argument(@Nullable String value, int offset) {}
}
