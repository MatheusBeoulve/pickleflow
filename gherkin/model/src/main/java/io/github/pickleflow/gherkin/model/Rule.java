package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable representation of a business Rule block in a Gherkin feature file.
 *
 * @param name        rule title (defaults to empty string)
 * @param description the description lines under its header as Gherkin keeps them: as written, indentation
 *                    included, from its first text line to its last (defaults to empty string)
 * @param tags        unmodifiable list of rule-level tags
 * @param background  optional rule-specific {@link Background}, or {@code null}
 * @param scenarios   unmodifiable list of scenarios illustrating this rule
 * @param sourceUri   the file it was read from, or {@code null}
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @param rawKeyword  its keyword as written, such as {@code Regra}, or {@code null} when not known
 * @since 0.1.0
 */
public record Rule(
        String name,
        String description,
        List<Tag> tags,
        @Nullable Background background,
        List<Scenario> scenarios,
        @Nullable URI sourceUri,
        int line,
        int column,
        @Nullable String rawKeyword
) implements Located {

    /**
     * Fills what is missing: a {@code null} name, description, tag or scenario list becomes empty, a line below 1
     * becomes 1 and a negative column 0.
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Rule {
        name = name != null ? name : "";
        description = description != null ? description : "";
        tags = tags != null ? List.copyOf(tags) : List.of();
        scenarios = scenarios != null ? List.copyOf(scenarios) : List.of();
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs a rule with line number defaulted to {@code 1}.
     *
     * @param name        rule title
     * @param description description text
     * @param tags        rule-level tags
     * @param background  optional rule background, or {@code null}
     * @param scenarios   scenarios within this rule
     */
    public Rule(String name, String description, List<Tag> tags, @Nullable Background background,
                List<Scenario> scenarios) {
        this(name, description, tags, background, scenarios, null, 1, 0);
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
     * A rule whose keyword as written is not known.
     *
     * @param name see the component
     * @param description see the component
     * @param tags see the component
     * @param background see the component
     * @param scenarios see the component
     * @param sourceUri see the component
     * @param line see the component
     * @param column see the component
     */
    public Rule(
            String name,
            String description,
            List<Tag> tags,
            @Nullable Background background,
            List<Scenario> scenarios,
            @Nullable URI sourceUri,
            int line,
            int column) {
        this(name, description, tags, background, scenarios, sourceUri, line, column, null);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Rule} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this rule's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .name(name)
                .description(description)
                .tags(tags)
                .background(background)
                .scenarios(scenarios)
                .sourceUri(sourceUri)
                .line(line)
                .column(column)
                .rawKeyword(rawKeyword);
    }

    /**
     * Fluent builder for constructing {@link Rule} instances.
     */
    public static final class Builder {

        private String name = "";
        private String description = "";
        private final List<Tag> tags = new ArrayList<>();
        private @Nullable Background background;
        private final List<Scenario> scenarios = new ArrayList<>();
        private @Nullable URI sourceUri;
        private int line = 1;
        private int column;
        private @Nullable String rawKeyword;

        private Builder() {}

        /**
         * @param name the rule's name, empty for none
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
         * @param background the rule's Background, or {@code null} for none
         * @return this builder
         */
        public Builder background(@Nullable Background background) {
            this.background = background;
            return this;
        }

        /**
         * @param scenarios the scenarios, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder scenarios(@Nullable List<? extends @Nullable Scenario> scenarios) {
            this.scenarios.clear();
            if (scenarios != null) {
                for (Scenario scenario : scenarios) {
                    if (scenario != null) {
                        this.scenarios.add(scenario);
                    }
                }
            }
            return this;
        }

        /**
         * @param scenario a scenario to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addScenario(@Nullable Scenario scenario) {
            if (scenario != null) {
                this.scenarios.add(scenario);
            }
            return this;
        }

        /**
         * @param sourceUri the file the rule was read from, or {@code null}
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
         * @param rawKeyword the keyword as written, such as {@code Regra}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /** @return the rule */
        public Rule build() {
            return new Rule(name, description, tags, background, scenarios, sourceUri, line, column, rawKeyword);
        }
    }
}
