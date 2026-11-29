package io.pickleflow.gherkin.api;

import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringViolation;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Collection;
import java.util.List;

/**
 * Entry point to Extended Gherkin: parse, write, format, expand, query, validate, and resolve features.
 *
 * @since 1.0.0
 */
public interface Gherkin {

    /**
     * Parses Gherkin text into features, attaching an optional {@code source} URI.
     *
     * @param text   Gherkin text
     * @param source optional source URI attached to the parsed features
     * @return parsed features, in order
     * @throws GherkinSyntaxException if the text is not valid Gherkin
     */
    List<Feature> parse(String text, @Nullable URI source);

    /**
     * Formats and serializes features back to Gherkin source text.
     *
     * @param features features of one document
     * @return formatted Gherkin text
     */
    String write(List<Feature> features);

    /**
     * Formats Gherkin text with this instance's dialects and DocString languages, broken text included.
     *
     * @param text Gherkin text
     * @return formatted text
     */
    String format(String text);

    /**
     * Expands Scenario Outlines of {@code feature} into one scenario per Examples row.
     *
     * @param feature feature to expand
     * @return feature with its outlines expanded
     */
    Feature expand(Feature feature);

    /**
     * Parses a PickleFlow Query Language expression.
     *
     * @param query query text (for example {@code "@smoke AND @Retry(maxAttempts >= 2)"})
     * @return parsed query expression
     * @throws QuerySyntaxException if {@code query} is invalid
     */
    QueryExpression query(String query);

    /**
     * Filters scenarios matching {@code query} across {@code features}.
     *
     * @param features features to search
     * @param query    query text
     * @return matching scenarios, in order
     * @throws QuerySyntaxException if {@code query} is invalid
     */
    List<Scenario> scenarios(List<Feature> features, String query);

    /**
     * Validates tags across {@code features} against {@code tagTypes}.
     *
     * @param features features to check
     * @param tagTypes declared tag schemas
     * @return violations found, in document order
     */
    List<MetaTagViolation> validate(Collection<Feature> features, Collection<TagType> tagTypes);

    /**
     * Checks DocString contents with this instance's configured {@link #docStringLanguages()}.
     *
     * @param features features to check
     * @return problems found, in document order
     */
    List<DocStringViolation> validateDocStrings(Collection<Feature> features);

    /**
     * @return dialects used when reading, formatting, and writing features
     */
    GherkinDialects dialects();

    /**
     * @return DocString languages used for DocString validation and formatting
     */
    DocStringLanguages docStringLanguages();

    /**
     * @return project vocabulary configured for this instance
     */
    GherkinVocabulary vocabulary();

    /**
     * @return stateless interpolator configured for this instance
     */
    Interpolator interpolator();
}
