package io.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable representation of a Gherkin feature AST loaded by a {@code FeatureSource} and
 * parsed by a {@code FeatureParser}.
 *
 * @param language    Gherkin spoken language code (defaults to {@code "en"})
 * @param extended    whether Extended Gherkin annotation-tag syntax is enabled
 * @param name        feature title (defaults to empty string)
 * @param description feature description (defaults to empty string)
 * @param tags        unmodifiable list of feature-level tags
 * @param background  optional feature-level {@link Background}, or {@code null}
 * @param scenarios   unmodifiable list of top-level {@link Scenario} definitions
 * @param rules       unmodifiable list of {@link Rule} blocks
 * @param comments    unmodifiable list of {@link Comment}s from the source document
 * @param sourceUri   source resource URI, or {@code null}
 * @param line        1-based line number of the Feature header (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @since 1.0.0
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
        int column
) implements Located {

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
                .column(column);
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

        private Builder() {}

        public Builder language(String language) {
            this.language = language;
            return this;
        }

        public Builder extended(boolean extended) {
            this.extended = extended;
            return this;
        }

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

        public Builder background(@Nullable Background background) {
            this.background = background;
            return this;
        }

        public Builder scenarios(List<Scenario> scenarios) {
            this.scenarios.clear();
            if (scenarios != null) {
                scenarios.stream().filter(Objects::nonNull).forEach(this.scenarios::add);
            }
            return this;
        }

        public Builder addScenario(Scenario scenario) {
            if (scenario != null) {
                this.scenarios.add(scenario);
            }
            return this;
        }

        public Builder rules(List<Rule> rules) {
            this.rules.clear();
            if (rules != null) {
                rules.stream().filter(Objects::nonNull).forEach(this.rules::add);
            }
            return this;
        }

        public Builder addRule(Rule rule) {
            if (rule != null) {
                this.rules.add(rule);
            }
            return this;
        }

        public Builder comments(List<Comment> comments) {
            this.comments.clear();
            if (comments != null) {
                comments.stream().filter(Objects::nonNull).forEach(this.comments::add);
            }
            return this;
        }

        public Builder addComment(Comment comment) {
            if (comment != null) {
                this.comments.add(comment);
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
                    column
            );
        }
    }
}
