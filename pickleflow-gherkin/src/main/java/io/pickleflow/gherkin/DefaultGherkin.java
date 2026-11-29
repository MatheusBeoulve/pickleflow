package io.pickleflow.gherkin;

import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.docstring.DocStrings;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringViolation;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QueryLanguageParser;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.parser.GherkinParser;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.gherkin.writer.GherkinWriter;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Standard portable {@link Gherkin} implementation: reads and writes with {@link GherkinParser} and
 * {@link GherkinWriter}, resolves placeholders and delegates expressions with {@link DefaultInterpolator}, expands
 * outlines with {@link Outlines}, parses and evaluates queries with {@link QueryLanguageParser} and {@link Queries},
 * and validates tags and DocStrings with {@link MetaTagValidator} and {@link DocStrings}.
 *
 * @since 1.0.0
 */
public final class DefaultGherkin implements Gherkin {

    private static final DefaultGherkin STANDARD = builder().build();

    private final GherkinDialects dialects;
    private final GherkinVocabulary vocabulary;
    private final DocStringLanguages docStringLanguages;
    private final GherkinParser parser;
    private final GherkinWriter writer;
    private final GherkinSyntaxParser syntaxParser;
    private final @Nullable ExpressionEngine expressions;
    private final Interpolator interpolator;

    private DefaultGherkin(Builder builder) {
        this.dialects = builder.dialects;
        this.vocabulary = builder.vocabulary;
        DocStringLanguages languages = builder.docStringLanguages;
        for (DocStringLanguage language : builder.addedLanguages) {
            languages = languages.with(language);
        }
        this.docStringLanguages = languages;
        this.syntaxParser = new GherkinSyntaxParser(this.dialects);
        this.parser = new GherkinParser(this.dialects);
        this.writer = new GherkinWriter(this.dialects, languages);
        this.expressions = builder.expressions;
        this.interpolator = DefaultInterpolator.of(builder.valueSyntax, this.expressions);
    }

    /**
     * @return standard instance configured with English dialects, no DocString languages, {@link ValueSyntax#DEFAULT},
     *         and no {@link ExpressionEngine}
     */
    public static DefaultGherkin standard() {
        return STANDARD;
    }

    /**
     * @return builder starting from {@link #standard()}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @return builder initialized from this instance's configuration
     */
    public Builder toBuilder() {
        Builder copy = new Builder();
        copy.dialects = dialects;
        copy.vocabulary = vocabulary;
        copy.docStringLanguages = docStringLanguages;
        copy.valueSyntax = interpolator.syntax();
        copy.expressions = expressions;
        return copy;
    }

    @Override
    public List<Feature> parse(String text, @Nullable URI source) {
        return parser.read(text, source);
    }

    @Override
    public String write(List<Feature> features) {
        return writer.write(features);
    }

    @Override
    public String format(String text) {
        return GherkinFormatter.format(syntaxParser.parse(Objects.requireNonNull(text, "text")), docStringLanguages);
    }

    @Override
    public Feature expand(Feature feature) {
        return Outlines.expand(feature);
    }

    @Override
    public QueryExpression query(String query) {
        return QueryLanguageParser.parse(query);
    }

    @Override
    public List<Scenario> scenarios(List<Feature> features, String query) {
        return Queries.filterScenarios(features, query(query));
    }

    @Override
    public List<MetaTagViolation> validate(Collection<Feature> features, Collection<TagType> tagTypes) {
        return MetaTagValidator.of(tagTypes).validate(features);
    }

    @Override
    public List<DocStringViolation> validateDocStrings(Collection<Feature> features) {
        return DocStrings.validate(features, docStringLanguages);
    }

    @Override
    public GherkinDialects dialects() {
        return dialects;
    }

    @Override
    public DocStringLanguages docStringLanguages() {
        return docStringLanguages;
    }

    @Override
    public GherkinVocabulary vocabulary() {
        return vocabulary;
    }

    @Override
    public Interpolator interpolator() {
        return interpolator;
    }

    /** Configures a {@link DefaultGherkin}. */
    public static final class Builder {

        private GherkinDialects dialects = GherkinDialects.standard();
        private GherkinVocabulary vocabulary = GherkinVocabulary.standard().toBuilder()
                .dialects(GherkinDialects.standard())
                .build();
        private DocStringLanguages docStringLanguages = DocStringLanguages.none();
        private final List<DocStringLanguage> addedLanguages = new ArrayList<>();
        private ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        private @Nullable ExpressionEngine expressions;

        private Builder() {}

        /**
         * @param dialects dialects used for parsing and writing features
         * @return this builder
         */
        public Builder dialects(GherkinDialects dialects) {
            this.dialects = Objects.requireNonNull(dialects, "dialects");
            this.vocabulary = this.vocabulary.toBuilder().dialects(this.dialects).build();
            return this;
        }

        /**
         * Applies a project vocabulary (its dialects and value syntax).
         *
         * @param vocabulary project vocabulary
         * @return this builder
         */
        public Builder vocabulary(GherkinVocabulary vocabulary) {
            this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
            this.dialects = vocabulary.dialects();
            this.valueSyntax = vocabulary.valueSyntax();
            return this;
        }

        /**
         * @param languages DocString languages replacing previously configured ones
         * @return this builder
         */
        public Builder docStringLanguages(DocStringLanguages languages) {
            this.docStringLanguages = Objects.requireNonNull(languages, "languages");
            this.addedLanguages.clear();
            return this;
        }

        /**
         * @param language DocString language appended to this configuration
         * @return this builder
         */
        public Builder docStringLanguage(DocStringLanguage language) {
            addedLanguages.add(Objects.requireNonNull(language, "language"));
            return this;
        }

        /**
         * @param syntax placeholder and expression syntax
         * @return this builder
         */
        public Builder valueSyntax(ValueSyntax syntax) {
            this.valueSyntax = Objects.requireNonNull(syntax, "syntax");
            this.vocabulary = this.vocabulary.toBuilder().valueSyntax(this.valueSyntax).build();
            return this;
        }

        /**
         * @param expressions pluggable expression engine evaluating {@code #{...}} expressions, or {@code null} for
         *                    placeholder-only resolution
         * @return this builder
         */
        public Builder expressions(@Nullable ExpressionEngine expressions) {
            this.expressions = expressions;
            return this;
        }

        /**
         * @return a configured {@link DefaultGherkin}
         */
        public DefaultGherkin build() {
            return new DefaultGherkin(this);
        }
    }
}
