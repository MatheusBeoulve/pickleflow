package io.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable representation of a Scenario (or Scenario Outline) in a Gherkin feature file.
 *
 * <p>When {@link #examples()} is non-empty, this scenario represents a parameterized Scenario Outline.</p>
 *
 * @param name        scenario name (defaults to empty string)
 * @param description description text (defaults to empty string)
 * @param tags        unmodifiable list of scenario tags
 * @param steps       unmodifiable list of {@link StepNode} steps
 * @param examples    unmodifiable list of {@link Examples} tables
 * @param sourceUri   optional source URI, or {@code null}
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @param origin      the Examples row it was {@linkplain Outlines#expand expanded} from, or {@code null} for a
 *                    scenario read or built as such
 * @since 1.0.0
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
        @Nullable ExampleRow origin
) implements Located {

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
     * Returns the canonical Gherkin keyword ({@code "Scenario Outline"} or {@code "Scenario"}).
     *
     * @return keyword string
     */
    public String keyword() {
        return isOutline() ? "Scenario Outline" : "Scenario";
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
                .origin(origin);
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
        private @Nullable ExampleRow origin;

        private Builder() {}

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder tags(List<Tag> tags) {
            this.tags.clear();
            if (tags != null) {
                tags.stream().filter(Objects::nonNull).forEach(this.tags::add);
            }
            return this;
        }

        public Builder addTag(Tag tag) {
            if (tag != null) {
                this.tags.add(tag);
            }
            return this;
        }

        public Builder steps(List<StepNode> steps) {
            this.steps.clear();
            if (steps != null) {
                steps.stream().filter(Objects::nonNull).forEach(this.steps::add);
            }
            return this;
        }

        public Builder addStep(StepNode step) {
            if (step != null) {
                this.steps.add(step);
            }
            return this;
        }

        public Builder examples(List<Examples> examples) {
            this.examples.clear();
            if (examples != null) {
                examples.stream().filter(Objects::nonNull).forEach(this.examples::add);
            }
            return this;
        }

        public Builder addExamples(Examples examples) {
            if (examples != null) {
                this.examples.add(examples);
            }
            return this;
        }

        public Builder sourceUri(@Nullable URI sourceUri) {
            this.sourceUri = sourceUri;
            return this;
        }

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

        public Scenario build() {
            return new Scenario(name, description, tags, steps, examples, sourceUri, line, column, origin);
        }
    }
}
