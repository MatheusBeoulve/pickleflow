package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable representation of a Gherkin feature AST loaded by a {@code FeatureSource} and
 * parsed by a {@code FeatureParser}.
 *
 * @param language    Gherkin spoken language code (defaults to {@code "en"})
 * @param extended    whether Extended Gherkin annotation-tag syntax is enabled
 * @param name        feature title (defaults to empty string)
 * @param description the description lines under its header as Gherkin keeps them: as written, indentation
 *                    included, from its first text line to its last (defaults to empty string)
 * @param tags        unmodifiable list of feature-level tags
 * @param background  optional feature-level {@link Background}, or {@code null}
 * @param scenarios   unmodifiable list of top-level {@link Scenario} definitions
 * @param rules       unmodifiable list of {@link Rule} blocks
 * @param comments    unmodifiable list of {@link Comment}s from the source document
 * @param sourceUri   source resource URI, or {@code null}
 * @param line        1-based line number of the Feature header (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @param rawKeyword  its keyword as written, such as {@code Funcionalidade}, or {@code null} when not known
 * @since 0.1.0
 */
public record Feature(
        String language,
        boolean extended,
        String name,
        String description,
        List<Tag> tags,
        @Nullable Background background,
        List<Scenario> scenarios,
        List<Rule> rules,
        List<Comment> comments,
        @Nullable URI sourceUri,
        int line,
        int column,
        @Nullable String rawKeyword
) implements Located {

    /**
     * Fills what is missing: a {@code null} or blank language becomes {@code en} (others are trimmed), a {@code null}
     * name, description, tag, scenario, rule or comment list becomes empty, a line below 1 becomes 1 and a negative
     * column 0.
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Feature {
        language = (language == null || language.isBlank()) ? "en" : language.trim();
        name = name != null ? name : "";
        description = description != null ? description : "";
        tags = tags != null ? List.copyOf(tags) : List.of();
        scenarios = scenarios != null ? List.copyOf(scenarios) : List.of();
        rules = rules != null ? List.copyOf(rules) : List.of();
        comments = comments != null ? List.copyOf(comments) : List.of();
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs a standard (non-extended) feature with line number defaulted to {@code 1}.
     *
     * @param language    Gherkin spoken language (e.g. {@code "en"})
     * @param name        feature name
     * @param description feature description
     * @param tags        feature-level tags
     * @param background  optional background, or {@code null}
     * @param scenarios   top-level scenarios
     * @param rules       rule blocks
     * @param comments    document comments
     * @param sourceUri   source URI, or {@code null}
     */
    public Feature(
            String language,
            String name,
            String description,
            List<Tag> tags,
            @Nullable Background background,
            List<Scenario> scenarios,
            List<Rule> rules,
            List<Comment> comments,
            @Nullable URI sourceUri
    ) {
        this(language, false, name, description, tags, background, scenarios, rules, comments, sourceUri, 1, 0);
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
     * Returns all scenarios in this feature: top-level {@link #scenarios()} followed by
     * all scenarios contained within {@link #rules()}.
     *
     * @return unmodifiable list of all scenarios
     */
    public List<Scenario> allScenarios() {
        if (rules.isEmpty()) {
            return scenarios;
        }
        List<Scenario> all = new ArrayList<>(scenarios);
        for (Rule rule : rules) {
            all.addAll(rule.scenarios());
        }
        return Collections.unmodifiableList(all);
    }

    /**
     * A feature whose keyword as written is not known.
     *
     * @param language see the component
     * @param extended see the component
     * @param name see the component
     * @param description see the component
     * @param tags see the component
     * @param background see the component
     * @param scenarios see the component
     * @param rules see the component
     * @param comments see the component
     * @param sourceUri see the component
     * @param line see the component
     * @param column see the component
     */
    public Feature(
            String language,
            boolean extended,
            String name,
            String description,
            List<Tag> tags,
            @Nullable Background background,
            List<Scenario> scenarios,
            List<Rule> rules,
            List<Comment> comments,
            @Nullable URI sourceUri,
            int line,
            int column) {
        this(language, extended, name, description, tags, background, scenarios, rules, comments, sourceUri, line, column, null);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Feature} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this feature's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .language(language)
                .extended(extended)
                .name(name)
                .description(description)
                .tags(tags)
                .background(background)
                .scenarios(scenarios)
                .rules(rules)
                .comments(comments)
                .sourceUri(sourceUri)
                .line(line)
                .column(column)
                .rawKeyword(rawKeyword);
    }

    /**
     * Fluent builder for {@link Feature}.
     */
    public static final class Builder {

        private String language = "en";
        private boolean extended = false;
        private String name = "";
        private String description = "";
        private final List<Tag> tags = new ArrayList<>();
        private @Nullable Background background;
        private final List<Scenario> scenarios = new ArrayList<>();
        private final List<Rule> rules = new ArrayList<>();
        private final List<Comment> comments = new ArrayList<>();
        private @Nullable URI sourceUri;
        private int line = 1;
        private int column;
        private @Nullable String rawKeyword;

        private Builder() {}

        /**
         * @param language the code of the dialect it is written in, such as {@code en}
         * @return this builder
         */
        public Builder language(String language) {
            this.language = language;
            return this;
        }

        /**
         * @param extended whether it is Extended Gherkin ({@code # extended: true})
         * @return this builder
         */
        public Builder extended(boolean extended) {
            this.extended = extended;
            return this;
        }

        /**
         * @param name the feature's name, empty for none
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
         * @param background the feature-level Background, or {@code null} for none
         * @return this builder
         */
        public Builder background(@Nullable Background background) {
            this.background = background;
            return this;
        }

        /**
         * @param scenarios the scenarios outside rules, replacing any given before; {@code null} ones are left out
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
         * @param rules the rules, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder rules(@Nullable List<? extends @Nullable Rule> rules) {
            this.rules.clear();
            if (rules != null) {
                for (Rule rule : rules) {
                    if (rule != null) {
                        this.rules.add(rule);
                    }
                }
            }
            return this;
        }

        /**
         * @param rule a rule to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addRule(@Nullable Rule rule) {
            if (rule != null) {
                this.rules.add(rule);
            }
            return this;
        }

        /**
         * @param comments the source comments, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder comments(@Nullable List<? extends @Nullable Comment> comments) {
            this.comments.clear();
            if (comments != null) {
                for (Comment comment : comments) {
                    if (comment != null) {
                        this.comments.add(comment);
                    }
                }
            }
            return this;
        }

        /**
         * @param comment a comment to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addComment(@Nullable Comment comment) {
            if (comment != null) {
                this.comments.add(comment);
            }
            return this;
        }

        /**
         * @param sourceUri the file the feature was read from, or {@code null}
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
         * @param rawKeyword the keyword as written, such as {@code Funcionalidade}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /** @return the feature */
        public Feature build() {
            return new Feature(
                    language,
                    extended,
                    name,
                    description,
                    tags,
                    background,
                    scenarios,
                    rules,
                    comments,
                    sourceUri,
                    line,
                    column,
                    rawKeyword
            );
        }
    }
}
