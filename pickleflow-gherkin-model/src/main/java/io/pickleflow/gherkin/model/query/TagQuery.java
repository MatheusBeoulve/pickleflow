package io.pickleflow.gherkin.model.query;

import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Fluent query over the tags written in features, in document order: each feature's tags, then for each
 * top-level scenario its tags and its {@code Examples}' tags, then for each rule its tags followed by its
 * scenarios'. Values compare like the Query Language ({@link TagOperator}).
 *
 * <pre>{@code
 * List<String> priorities = TagQuery.from(features).named("Priority").findValuesAsString();
 * }</pre>
 *
 * @since 1.0.0
 */
public final class TagQuery {

    private final List<Tag> tags;
    private final List<Predicate<Tag>> filters = new ArrayList<>();

    private TagQuery(List<Tag> tags) {
        this.tags = tags;
    }

    /**
     * @param features features whose tags are queried
     * @return a new query
     */
    public static TagQuery from(List<Feature> features) {
        Objects.requireNonNull(features, "features must not be null");
        List<Tag> collected = new ArrayList<>();
        for (Feature feature : features) {
            collected.addAll(feature.tags());
            feature.scenarios().forEach(scenario -> addScenarioTags(scenario, collected));
            for (Rule rule : feature.rules()) {
                collected.addAll(rule.tags());
                rule.scenarios().forEach(scenario -> addScenarioTags(scenario, collected));
            }
        }
        return new TagQuery(List.copyOf(collected));
    }

    /**
     * @param feature feature whose tags are queried
     * @return a new query
     */
    public static TagQuery from(Feature feature) {
        return from(List.of(Objects.requireNonNull(feature, "feature must not be null")));
    }

    private static void addScenarioTags(Scenario scenario, List<Tag> collected) {
        collected.addAll(scenario.tags());
        for (Examples examples : scenario.examples()) {
            collected.addAll(examples.tags());
        }
    }

    // ── Filters ─────────────────────────────────────────────────────────────

    /** The tag is named {@code tagName}. */
    public TagQuery named(String tagName) {
        TagQueryExpression tag = TagQueryExpression.present(tagName);
        return add(tag::matchesTag);
    }

    /** The tag has attributes ({@code @Priority(2)}, {@code @Owner(team = "core")}). */
    public TagQuery annotationsOnly() {
        return add(Tag::isAnnotation);
    }

    /** The tag has no attributes ({@code @smoke}). */
    public TagQuery markersOnly() {
        return add(tag -> !tag.isAnnotation());
    }

    /** The tag's value equals {@code value}. */
    public TagQuery withValue(Object value) {
        String expected = TagCondition.text(value);
        return add(tag -> !tag.nameWithoutPrefix().isBlank()
                && TagQueryExpression.value(tag.nameWithoutPrefix(), TagOperator.EQUALS, expected).matchesTag(tag));
    }

    /** The tag's {@code attribute} equals {@code value}. */
    public TagQuery withAttribute(String attribute, Object value) {
        Objects.requireNonNull(attribute, "attribute must not be null");
        String expected = TagCondition.text(value);
        return add(tag -> !tag.nameWithoutPrefix().isBlank()
                && TagQueryExpression.attribute(tag.nameWithoutPrefix(), attribute, TagOperator.EQUALS, expected)
                        .matchesTag(tag));
    }

    /** The tag satisfies {@code predicate}. */
    public TagQuery matching(Predicate<Tag> predicate) {
        return add(Objects.requireNonNull(predicate, "predicate must not be null"));
    }

    // ── Terminal operations ─────────────────────────────────────────────────

    public List<Tag> find() {
        return stream().toList();
    }

    public Optional<Tag> findFirst() {
        return stream().findFirst();
    }

    /** {@link Tag#value()} of each matching tag that has one. */
    public List<Object> findValues() {
        return stream().map(Tag::value).flatMap(Optional::stream).toList();
    }

    /** {@link Tag#value()} of each matching tag as text, skipping tags without one. */
    public List<String> findValuesAsString() {
        return stream().map(Tag::value).flatMap(Optional::stream).map(String::valueOf)
                .filter(text -> !text.isBlank()).toList();
    }

    /** Distinct names (without {@code @}) of the matching tags, in order of appearance. */
    public Set<String> findTagNames() {
        Set<String> names = new LinkedHashSet<>();
        stream().forEach(tag -> names.add(tag.nameWithoutPrefix()));
        return Collections.unmodifiableSet(names);
    }

    public long count() {
        return stream().count();
    }

    public Stream<Tag> stream() {
        Stream<Tag> stream = tags.stream();
        for (Predicate<Tag> filter : filters) {
            stream = stream.filter(filter);
        }
        return stream;
    }

    private TagQuery add(Predicate<Tag> filter) {
        filters.add(filter);
        return this;
    }
}
