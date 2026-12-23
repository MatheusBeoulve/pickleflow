package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fluent query over {@link Feature}s. Filters chain and are applied by the terminal operations
 * ({@link #find()}, {@link #findFirst()}, {@link #count()}, {@link #exists()}, {@link #stream()}).
 *
 * <p>Tag filters look at the feature's own tags; {@link #where(QueryExpression)} and
 * {@link #withScenariosMatching(Predicate)} look into its scenarios.</p>
 *
 * <p>A query is immutable: each filter returns a new query, so one query can start several chains.</p>
 *
 * <pre>{@code
 * List<Feature> results = FeatureQuery.from(features)
 *         .taggedWith("@smoke")
 *         .nameContains("Login")
 *         .hasBackground()
 *         .find();
 * }</pre>
 *
 * @see ScenarioQuery
 * @since 0.1.0
 */
public final class FeatureQuery {

    private final List<Feature> source;
    private final List<Predicate<Feature>> filters;

    private FeatureQuery(List<Feature> source) {
        this(source, List.of());
    }

    private FeatureQuery(List<Feature> source, List<Predicate<Feature>> filters) {
        this.source = source;
        this.filters = filters;
    }

    /**
     * @param features the features to query
     * @return a new query
     */
    public static FeatureQuery from(List<Feature> features) {
        return new FeatureQuery(List.copyOf(Objects.requireNonNull(features, "features must not be null")));
    }

    // ── Tag filters ─────────────────────────────────────────────────────────

    /**
     * The feature carries the tag {@code tagName}.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return a new query that also keeps only such features
     */
    public FeatureQuery taggedWith(String tagName) {
        TagQueryExpression tag = TagQueryExpression.present(tagName);
        return add(feature -> feature.tags().stream().anyMatch(tag::matchesTag));
    }

    /**
     * The feature carries the tag {@code tagName} with a value equal to {@code value}.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @param value   the value it must have, compared as the Query Language compares
     * @return a new query that also keeps only such features
     */
    public FeatureQuery taggedWith(String tagName, Object value) {
        TagQueryExpression tag = TagQueryExpression.value(tagName, TagOperator.EQUALS, TagCondition.text(value));
        return add(feature -> feature.tags().stream().anyMatch(tag::matchesTag));
    }

    /**
     * The feature carries a tag satisfying {@code predicate}.
     *
     * @param predicate a test of one tag
     * @return a new query that also keeps only such features
     */
    public FeatureQuery taggedWith(Predicate<Tag> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return add(feature -> feature.tags().stream().anyMatch(predicate));
    }

    /**
     * The feature carries at least one of the tags.
     *
     * @param tagNames the tags' names
     * @return a new query that also keeps only such features
     */
    public FeatureQuery taggedWithAny(String... tagNames) {
        List<TagQueryExpression> tags = Stream.of(tagNames).map(TagQueryExpression::present).toList();
        return add(feature -> tags.stream().anyMatch(tag -> feature.tags().stream().anyMatch(tag::matchesTag)));
    }

    /**
     * The feature carries all of the tags.
     *
     * @param tagNames the tags' names
     * @return a new query that also keeps only such features
     */
    public FeatureQuery taggedWithAll(String... tagNames) {
        List<TagQueryExpression> tags = Stream.of(tagNames).map(TagQueryExpression::present).toList();
        return add(feature -> tags.stream().allMatch(tag -> feature.tags().stream().anyMatch(tag::matchesTag)));
    }

    /**
     * The feature does not carry the tag {@code tagName}.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return a new query that also keeps only such features
     */
    public FeatureQuery withoutTag(String tagName) {
        TagQueryExpression tag = TagQueryExpression.present(tagName);
        return add(feature -> feature.tags().stream().noneMatch(tag::matchesTag));
    }

    /**
     * Starts a condition on the feature's tags named {@code tagName}.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return the condition, which one of its methods adds to the query
     */
    public TagCondition<FeatureQuery> whereTag(String tagName) {
        return new TagCondition<>(tagName, condition -> add(feature -> feature.tags().stream().anyMatch(condition)));
    }

    // ── Structure and text filters ──────────────────────────────────────────

    /**
     * The feature uses Extended Gherkin.
     *
     * @return a new query that also keeps only such features
     */
    public FeatureQuery isExtended() {
        return add(Feature::extended);
    }

    /**
     * The feature has at least one rule.
     *
     * @return a new query that also keeps only such features
     */
    public FeatureQuery hasRules() {
        return add(feature -> !feature.rules().isEmpty());
    }

    /**
     * The feature has a background.
     *
     * @return a new query that also keeps only such features
     */
    public FeatureQuery hasBackground() {
        return add(feature -> feature.background() != null);
    }

    /**
     * The feature has between {@code min} and {@code max} scenarios (inclusive), counting those in rules.
     *
     * @param min the fewest it may have
     * @param max the most it may have
     * @return a new query that also keeps only such features
     */
    public FeatureQuery hasScenarioCount(int min, int max) {
        requireRange(min, max);
        return add(feature -> {
            int size = feature.allScenarios().size();
            return size >= min && size <= max;
        });
    }

    /**
     * The feature's name contains {@code text}, ignoring case.
     *
     * @param text the text to look for
     * @return a new query that also keeps only such features
     */
    public FeatureQuery nameContains(String text) {
        String lower = Objects.requireNonNull(text, "text must not be null").toLowerCase(Locale.ROOT);
        return add(feature -> feature.name().toLowerCase(Locale.ROOT).contains(lower));
    }

    /**
     * The feature's whole name matches {@code regex}.
     *
     * @param regex a regular expression the whole name must match
     * @return a new query that also keeps only such features
     */
    public FeatureQuery nameMatches(String regex) {
        Pattern pattern = Pattern.compile(Objects.requireNonNull(regex, "regex must not be null"));
        return add(feature -> pattern.matcher(feature.name()).matches());
    }

    /**
     * The feature's description contains {@code text}, ignoring case.
     *
     * @param text the text to look for
     * @return a new query that also keeps only such features
     */
    public FeatureQuery descriptionContains(String text) {
        String lower = Objects.requireNonNull(text, "text must not be null").toLowerCase(Locale.ROOT);
        return add(feature -> feature.description().toLowerCase(Locale.ROOT).contains(lower));
    }

    /**
     * One of the feature's scenarios (including those in rules) satisfies {@code predicate}.
     *
     * @param predicate a test of one scenario
     * @return a new query that also keeps only such features
     */
    public FeatureQuery withScenariosMatching(Predicate<Scenario> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return add(feature -> feature.allScenarios().stream().anyMatch(predicate));
    }

    // ── Query and custom filters ────────────────────────────────────────────

    /**
     * The feature matches {@code query} ({@link Queries#matches(Feature, QueryExpression)}).
     *
     * @param query the query it must match
     * @return a new query that also keeps only such features
     */
    public FeatureQuery where(QueryExpression query) {
        Objects.requireNonNull(query, "query must not be null");
        return add(feature -> Queries.matches(feature, query));
    }

    /**
     * The feature matches the Query Language text {@code query}.
     *
     * @param query the Query Language text it must match
     * @return a new query that also keeps only such features
     * @throws QuerySyntaxException if the text is malformed
     */
    public FeatureQuery where(String query) {
        return where(Queries.parse(query));
    }

    /**
     * The feature satisfies {@code predicate}.
     *
     * @param predicate the test it must pass
     * @return a new query that also keeps only such features
     */
    public FeatureQuery matching(Predicate<Feature> predicate) {
        return add(Objects.requireNonNull(predicate, "predicate must not be null"));
    }

    // ── Terminal operations ─────────────────────────────────────────────────

    /** @return the features every filter keeps, in order */
    public List<Feature> find() {
        return stream().toList();
    }

    /** @return the first feature every filter keeps, if any */
    public Optional<Feature> findFirst() {
        return stream().findFirst();
    }

    /** @return how many features every filter keeps */
    public long count() {
        return stream().count();
    }

    /** @return whether any feature passes every filter */
    public boolean exists() {
        return stream().findAny().isPresent();
    }

    /** @return the features every filter keeps, in order, read as the stream is */
    public Stream<Feature> stream() {
        Stream<Feature> stream = source.stream();
        for (Predicate<Feature> filter : filters) {
            stream = stream.filter(filter);
        }
        return stream;
    }

    private FeatureQuery add(Predicate<Feature> filter) {
        List<Predicate<Feature>> more = new ArrayList<>(filters);
        more.add(Objects.requireNonNull(filter, "filter"));
        return new FeatureQuery(source, List.copyOf(more));
    }

    static void requireRange(int min, int max) {
        if (min < 0) {
            throw new IllegalArgumentException("min must be >= 0, was: " + min);
        }
        if (min > max) {
            throw new IllegalArgumentException("min (" + min + ") must be <= max (" + max + ")");
        }
    }
}
