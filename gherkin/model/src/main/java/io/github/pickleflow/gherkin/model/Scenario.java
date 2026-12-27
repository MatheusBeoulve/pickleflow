package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable representation of a Scenario (or Scenario Outline) in a Gherkin feature file.
 *
 * <p>When {@link #examples()} is non-empty, this scenario represents a parameterized Scenario Outline.</p>
 *
 * @param name        scenario name (defaults to empty string)
 * @param description the description lines under its header as Gherkin keeps them: as written, indentation
 *                    included, from its first text line to its last (defaults to empty string)
 * @param tags        unmodifiable list of scenario tags
 * @param steps       unmodifiable list of {@link StepNode} steps
 * @param examples    unmodifiable list of {@link Examples} tables
 * @param sourceUri   optional source URI, or {@code null}
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @param origin      the Examples row it was expanded from, as an outline expands, or {@code null} for a scenario
 *                    read or built as such
 * @param rawKeyword  its keyword as written, such as {@code Cenário}, or {@code null} when not known
 * @since 0.1.0
 */
public record Scenario(
        String name,
        String description,
        List<Tag> tags,
        List<StepNode> steps,
        List<Examples> examples,
        @Nullable URI sourceUri,
        int line,
        int column,
        @Nullable ExampleRow origin,
        @Nullable String rawKeyword
) implements Located {

    /**
     * Fills what is missing: a {@code null} name, description, tag, step or Examples list becomes empty, a line below 1
     * becomes 1 and a negative column 0.
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Scenario {
        name = name != null ? name : "";
        description = description != null ? description : "";
        tags = tags != null ? List.copyOf(tags) : List.of();
        steps = steps != null ? List.copyOf(steps) : List.of();
        examples = examples != null ? List.copyOf(examples) : List.of();
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs a scenario without a source URI and with line number defaulted to {@code 1}.
     *
     * @param name        scenario name
     * @param description scenario description
     * @param tags        scenario tags
     * @param steps       scenario steps
     * @param examples    examples tables (non-empty indicates a Scenario Outline)
     */
    public Scenario(String name, String description, List<Tag> tags, List<StepNode> steps, List<Examples> examples) {
        this(name, description, tags, steps, examples, null, 1, 0, null);
    }

    /**
     * Returns a slug identifier derived from {@link #name()}: lower case, diacritics removed, whitespace as
     * {@code -}, letters and digits of any script kept. Names that differ only in punctuation, case or accents
     * share a slug, so it is not unique; use source URI and line to identify a node.
     *
     * @return slug identifier
     */
    public String id() {
        return SlugHelper.toSlug(name);
    }

    /**
     * Returns {@code true} when this scenario declares one or more {@link Examples} tables.
     *
     * @return {@code true} if parameterized as a Scenario Outline
     */
    public boolean isOutline() {
        return !examples.isEmpty();
    }

    /**
     * Returns the canonical Gherkin keyword ({@code "Scenario Outline"} or {@code "Scenario"}), including for an
     * expanded row an outline produced.
     *
     * @return keyword string
     */
    public String keyword() {
        return isOutline() || origin != null ? "Scenario Outline" : "Scenario";
    }

    /**
     * A scenario whose keyword as written is not known.
     *
     * @param name see the component
     * @param description see the component
     * @param tags see the component
     * @param steps see the component
     * @param examples see the component
     * @param sourceUri see the component
     * @param line see the component
     * @param column see the component
     * @param origin see the component
     */
    public Scenario(
            String name,
            String description,
            List<Tag> tags,
            List<StepNode> steps,
            List<Examples> examples,
            @Nullable URI sourceUri,
            int line,
            int column,
            @Nullable ExampleRow origin) {
        this(name, description, tags, steps, examples, sourceUri, line, column, origin, null);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Scenario} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this scenario's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .name(name)
                .description(description)
                .tags(tags)
                .steps(steps)
                .examples(examples)
                .sourceUri(sourceUri)
                .line(line)
                .column(column)
                .origin(origin)
                .rawKeyword(rawKeyword);
    }

    /**
     * Fluent builder for constructing {@link Scenario} instances.
     */
    public static final class Builder {

        private String name = "";
        private String description = "";
        private final List<Tag> tags = new ArrayList<>();
        private final List<StepNode> steps = new ArrayList<>();
        private final List<Examples> examples = new ArrayList<>();
        private @Nullable URI sourceUri;
        private int line = 1;
        private int column;
        private @Nullable String rawKeyword;
        private @Nullable ExampleRow origin;

        private Builder() {}

        /**
         * @param name the scenario's name, empty for none
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * @param description the description lines under the header
         * @return this builder
         */
        public Builder description(String description) {
            this.description = description;
            return this;
        }

        /**
         * @param tags the tags, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder tags(@Nullable List<? extends @Nullable Tag> tags) {
            this.tags.clear();
            if (tags != null) {
                for (Tag tag : tags) {
                    if (tag != null) {
                        this.tags.add(tag);
                    }
                }
            }
            return this;
        }

        /**
         * @param tag a tag to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addTag(@Nullable Tag tag) {
            if (tag != null) {
                this.tags.add(tag);
            }
            return this;
        }

        /**
         * @param steps the steps, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder steps(@Nullable List<? extends @Nullable StepNode> steps) {
            this.steps.clear();
            if (steps != null) {
                for (StepNode step : steps) {
                    if (step != null) {
                        this.steps.add(step);
                    }
                }
            }
            return this;
        }

        /**
         * @param step a step to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addStep(@Nullable StepNode step) {
            if (step != null) {
                this.steps.add(step);
            }
            return this;
        }

        /**
         * @param examples the Examples tables, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder examples(@Nullable List<? extends @Nullable Examples> examples) {
            this.examples.clear();
            if (examples != null) {
                for (Examples example : examples) {
                    if (example != null) {
                        this.examples.add(example);
                    }
                }
            }
            return this;
        }

        /**
         * @param examples an Examples table to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addExamples(@Nullable Examples examples) {
            if (examples != null) {
                this.examples.add(examples);
            }
            return this;
        }

        /**
         * @param sourceUri the file the scenario was read from, or {@code null}
         * @return this builder
         */
        public Builder sourceUri(@Nullable URI sourceUri) {
            this.sourceUri = sourceUri;
            return this;
        }

        /**
         * @param line the 1-based line of the header
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /**
         * @param column the 1-based column of the keyword, or {@code 0} if unknown
         * @return this builder
         */
        public Builder column(int column) {
            this.column = column;
            return this;
        }

        /**
         * @param origin the Examples row this scenario was expanded from, or {@code null}
         * @return this builder
         */
        public Builder origin(@Nullable ExampleRow origin) {
            this.origin = origin;
            return this;
        }

        /**
         * @param rawKeyword the keyword as written, such as {@code Cenário}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /** @return the scenario */
        public Scenario build() {
            return new Scenario(name, description, tags, steps, examples, sourceUri, line, column, origin, rawKeyword);
        }
    }
}
