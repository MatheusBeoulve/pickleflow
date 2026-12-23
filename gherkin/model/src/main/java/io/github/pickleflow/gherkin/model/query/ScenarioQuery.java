package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fluent query over the scenarios of features, including those in rules. Filters chain and are applied by the
 * terminal operations ({@link #find()}, {@link #findFirst()}, {@link #count()}, {@link #exists()},
 * {@link #stream()}, {@link #groupByFeature()}).
 *
 * <p>Tag filters see the tags in effect for a scenario, as the Query Language does: its own and its
 * {@code Examples}' tags, plus those inherited from its rule and feature.</p>
 *
 * <p>A query is immutable: each filter returns a new query, so one query can start several chains.</p>
 *
 * <pre>{@code
 * List<Scenario> results = ScenarioQuery.from(features)
 *         .taggedWith("@smoke")
 *         .outlines()
 *         .find();
 * }</pre>
 *
 * @see FeatureQuery
 * @since 0.1.0
 */
public final class ScenarioQuery {

    private final List<ModelQueryTarget> source;
    private final List<Predicate<ModelQueryTarget>> filters;

    private ScenarioQuery(List<ModelQueryTarget> source) {
        this(source, List.of());
    }

    private ScenarioQuery(List<ModelQueryTarget> source, List<Predicate<ModelQueryTarget>> filters) {
        this.source = source;
        this.filters = filters;
    }

    /**
     * @param features features whose scenarios are queried
     * @return a new query
     */
    public static ScenarioQuery from(List<Feature> features) {
        Objects.requireNonNull(features, "features must not be null");
        List<ModelQueryTarget> targets = new ArrayList<>();
        for (Feature feature : features) {
            targets.addAll(ModelQueryTarget.scenariosOf(feature));
        }
        return new ScenarioQuery(List.copyOf(targets));
    }

    /**
     * @param feature feature whose scenarios are queried
     * @return a new query
     */
    public static ScenarioQuery from(Feature feature) {
        return from(List.of(Objects.requireNonNull(feature, "feature must not be null")));
    }

    // ── Tag filters ─────────────────────────────────────────────────────────

    /**
     * The tag {@code tagName} is in effect for the scenario.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery taggedWith(String tagName) {
        return add(TagQueryExpression.present(tagName)::matches);
    }

    /**
     * The tag {@code tagName} nearest to the scenario has a value equal to {@code value}.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @param value   the value it must have, compared as the Query Language compares
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery taggedWith(String tagName, Object value) {
        return add(TagQueryExpression.value(tagName, TagOperator.EQUALS, TagCondition.text(value))::matches);
    }

    /**
     * A tag in effect for the scenario satisfies {@code predicate}.
     *
     * @param predicate a test of one tag
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery taggedWith(Predicate<Tag> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return add(target -> target.tags().stream().anyMatch(predicate));
    }

    /**
     * At least one of the tags is in effect for the scenario.
     *
     * @param tagNames the tags' names
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery taggedWithAny(String... tagNames) {
        List<TagQueryExpression> tags = Stream.of(tagNames).map(TagQueryExpression::present).toList();
        return add(target -> tags.stream().anyMatch(tag -> tag.matches(target)));
    }

    /**
     * All of the tags are in effect for the scenario.
     *
     * @param tagNames the tags' names
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery taggedWithAll(String... tagNames) {
        List<TagQueryExpression> tags = Stream.of(tagNames).map(TagQueryExpression::present).toList();
        return add(target -> tags.stream().allMatch(tag -> tag.matches(target)));
    }

    /**
     * The tag {@code tagName} is not in effect for the scenario.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery withoutTag(String tagName) {
        TagQueryExpression tag = TagQueryExpression.present(tagName);
        return add(target -> !tag.matches(target));
    }

    /**
     * Starts a condition on the tags named {@code tagName} at the nearest level carrying that tag.
     *
     * @param tagName the tag's name, with or without its {@code @}
     * @return the condition, which one of its methods adds to the query
     */
    public TagCondition<ScenarioQuery> whereTag(String tagName) {
        return new TagCondition<>(tagName, condition -> add(target -> {
            for (List<Tag> level : target.levelsNearestFirst()) {
                boolean hasNamed = false;
                for (Tag tag : level) {
                    if (tag.matchesName(tagName)) {
                        hasNamed = true;
                        if (condition.test(tag)) {
                            return true;
                        }
                    }
                }
                if (hasNamed) {
                    return false;
                }
            }
            return false;
        }));
    }

    // ── Structure and text filters ──────────────────────────────────────────

    /**
     * The scenario is an outline (has {@code Examples}) or an expanded row of one.
     *
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery outlines() {
        return addScenario(scenario -> scenario.isOutline() || scenario.origin() != null);
    }

    /**
     * The scenario is not an outline and is not an expanded outline row.
     *
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery regular() {
        return addScenario(scenario -> !scenario.isOutline() && scenario.origin() == null);
    }

    /**
     * The scenario is inside a rule.
     *
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery inRule() {
        return add(target -> target.rule().isPresent());
    }

    /**
     * The scenario's name contains {@code text}, ignoring case.
     *
     * @param text the text to look for
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery nameContains(String text) {
        String lower = Objects.requireNonNull(text, "text must not be null").toLowerCase(Locale.ROOT);
        return addScenario(scenario -> scenario.name().toLowerCase(Locale.ROOT).contains(lower));
    }

    /**
     * The scenario's whole name matches {@code regex}.
     *
     * @param regex a regular expression the whole name must match
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery nameMatches(String regex) {
        Pattern pattern = Pattern.compile(Objects.requireNonNull(regex, "regex must not be null"));
        return addScenario(scenario -> pattern.matcher(scenario.name()).matches());
    }

    /**
     * The scenario has between {@code min} and {@code max} steps (inclusive), not counting the background.
     *
     * @param min the fewest it may have
     * @param max the most it may have
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery withStepCount(int min, int max) {
        FeatureQuery.requireRange(min, max);
        return addScenario(scenario -> scenario.steps().size() >= min && scenario.steps().size() <= max);
    }

    /**
     * One of the scenario's steps satisfies {@code predicate}.
     *
     * @param predicate a test of one step
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery withStepMatching(Predicate<StepNode> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return addScenario(scenario -> scenario.steps().stream().anyMatch(predicate));
    }

    // ── Query and custom filters ────────────────────────────────────────────

    /**
     * The scenario matches {@code query}.
     *
     * @param query the query it must match
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery where(QueryExpression query) {
        return add(Objects.requireNonNull(query, "query must not be null")::matches);
    }

    /**
     * The scenario matches the Query Language text {@code query}.
     *
     * @param query the Query Language text it must match
     * @return a new query that also keeps only such scenarios
     * @throws QuerySyntaxException if the text is malformed
     */
    public ScenarioQuery where(String query) {
        return where(Queries.parse(query));
    }

    /**
     * The scenario satisfies {@code predicate}.
     *
     * @param predicate the test it must pass
     * @return a new query that also keeps only such scenarios
     */
    public ScenarioQuery matching(Predicate<Scenario> predicate) {
        return addScenario(Objects.requireNonNull(predicate, "predicate must not be null"));
    }

    // ── Terminal operations ─────────────────────────────────────────────────

    /** @return the scenarios every filter keeps, in order */
    public List<Scenario> find() {
        return stream().toList();
    }

    /** @return the first scenario every filter keeps, if any */
    public Optional<Scenario> findFirst() {
        return stream().findFirst();
    }

    /** @return how many scenarios every filter keeps */
    public long count() {
        return filtered().count();
    }

    /** @return whether any scenario passes every filter */
    public boolean exists() {
        return filtered().findAny().isPresent();
    }

    /** @return the scenarios every filter keeps, in order, read as the stream is */
    public Stream<Scenario> stream() {
        return filtered().map(target -> target.scenario().orElseThrow());
    }

    /**
     * Matching scenarios grouped by their feature, in document order.
     *
     * @return unmodifiable map of feature to its matching scenarios
     */
    public Map<Feature, List<Scenario>> groupByFeature() {
        Map<Feature, List<Scenario>> grouped = new LinkedHashMap<>();
        filtered().forEach(target -> grouped.computeIfAbsent(target.feature(), feature -> new ArrayList<>())
                .add(target.scenario().orElseThrow()));
        grouped.replaceAll((feature, scenarios) -> List.copyOf(scenarios));
        return Collections.unmodifiableMap(grouped);
    }

    private Stream<ModelQueryTarget> filtered() {
        Stream<ModelQueryTarget> stream = source.stream();
        for (Predicate<ModelQueryTarget> filter : filters) {
            stream = stream.filter(filter);
        }
        return stream;
    }

    private ScenarioQuery add(Predicate<ModelQueryTarget> filter) {
        List<Predicate<ModelQueryTarget>> more = new ArrayList<>(filters);
        more.add(Objects.requireNonNull(filter, "filter"));
        return new ScenarioQuery(source, List.copyOf(more));
    }

    private ScenarioQuery addScenario(Predicate<Scenario> filter) {
        return add(target -> filter.test(target.scenario().orElseThrow()));
    }
}
