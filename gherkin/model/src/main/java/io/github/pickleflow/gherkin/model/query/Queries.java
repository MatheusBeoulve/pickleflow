package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.tag.TagType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Evaluates {@link QueryExpression}s over Gherkin features.
 *
 * <p>A scenario matches when its {@link ModelQueryTarget} does. A feature matches when one of its scenarios
 * does, or, for a feature without scenarios, when its feature-level target does.</p>
 *
 * @since 0.1.0
 */
public final class Queries {

    private Queries() {}

    /**
     * Parses PickleFlow Query Language text.
     *
     * @param query query text
     * @return the expression; one matching every target ({@code *}) for null or blank text
     * @throws QuerySyntaxException if the text is malformed
     */
    public static QueryExpression parse(String query) {
        return QueryLanguageParser.parse(query);
    }

    /**
     * Scenarios matching {@code query}, in document order.
     *
     * @param features features to search
     * @param query    query
     * @return matching scenarios
     */
    public static List<Scenario> filterScenarios(List<Feature> features, QueryExpression query) {
        Objects.requireNonNull(query, "query must not be null");
        List<Scenario> result = new ArrayList<>();
        for (Feature feature : features) {
            for (ModelQueryTarget target : ModelQueryTarget.scenariosOf(feature)) {
                if (query.matches(target)) {
                    result.add(target.scenario().orElseThrow());
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Scenarios matching the Query Language text {@code query}.
     *
     * @param features features to search
     * @param query    Query Language text
     * @return the matching scenarios, in order
     * @throws QuerySyntaxException if the text is malformed
     */
    public static List<Scenario> filterScenarios(List<Feature> features, String query) {
        return filterScenarios(features, parse(query));
    }

    /**
     * Scenarios matching the Query Language text {@code query}, with tag aliases from {@code tagTypes} treated like
     * their canonical tag names.
     *
     * @param features  features to search
     * @param query     Query Language text
     * @param tagTypes  the vocabulary's tag types, for alias matching
     * @return the matching scenarios, in order
     * @throws QuerySyntaxException if the text is malformed
     */
    public static List<Scenario> filterScenarios(List<Feature> features, String query, List<TagType> tagTypes) {
        return filterScenarios(features, QueryExpressions.withTagAliases(parse(query), tagTypes));
    }

    /**
     * Features matching {@code query}, each reduced to its matching scenarios; rules left without scenarios are
     * dropped.
     *
     * @param features features to search
     * @param query    query
     * @return matching, pruned features
     */
    public static List<Feature> filterFeatures(List<Feature> features, QueryExpression query) {
        Objects.requireNonNull(query, "query must not be null");
        List<Feature> result = new ArrayList<>();
        for (Feature feature : features) {
            if (feature.allScenarios().isEmpty()) {
                if (query.matches(ModelQueryTarget.of(feature))) {
                    result.add(feature);
                }
                continue;
            }
            List<Scenario> scenarios = new ArrayList<>();
            for (Scenario scenario : feature.scenarios()) {
                if (query.matches(ModelQueryTarget.of(feature, null, scenario))) {
                    scenarios.add(scenario);
                }
            }
            List<Rule> rules = new ArrayList<>();
            for (Rule rule : feature.rules()) {
                List<Scenario> kept = new ArrayList<>();
                for (Scenario scenario : rule.scenarios()) {
                    if (query.matches(ModelQueryTarget.of(feature, rule, scenario))) {
                        kept.add(scenario);
                    }
                }
                if (!kept.isEmpty()) {
                    rules.add(rule.toBuilder().scenarios(kept).build());
                }
            }
            if (!scenarios.isEmpty() || !rules.isEmpty()) {
                result.add(feature.toBuilder().scenarios(scenarios).rules(rules).build());
            }
        }
        return List.copyOf(result);
    }

    /**
     * Features matching the Query Language text {@code query}, pruned like
     * {@link #filterFeatures(List, QueryExpression)}.
     *
     * @param features features to search
     * @param query    Query Language text
     * @return matching, pruned features
     * @throws QuerySyntaxException if the text is malformed
     */
    public static List<Feature> filterFeatures(List<Feature> features, String query) {
        return filterFeatures(features, parse(query));
    }

    /**
     * Features matching the Query Language text {@code query}, pruned like
     * {@link #filterFeatures(List, QueryExpression)}, with tag aliases from {@code tagTypes} treated like their
     * canonical tag names.
     *
     * @param features features to search
     * @param query    Query Language text
     * @param tagTypes the vocabulary's tag types, for alias matching
     * @return matching, pruned features
     * @throws QuerySyntaxException if the text is malformed
     */
    public static List<Feature> filterFeatures(List<Feature> features, String query, List<TagType> tagTypes) {
        return filterFeatures(features, QueryExpressions.withTagAliases(parse(query), tagTypes));
    }

    /**
     * Whether {@code feature} matches {@code query}.
     *
     * @param feature feature to test
     * @param query   query
     * @return {@code true} if a scenario matches, or the feature has none and its feature-level target matches
     */
    public static boolean matches(Feature feature, QueryExpression query) {
        Objects.requireNonNull(query, "query must not be null");
        List<ModelQueryTarget> targets = ModelQueryTarget.scenariosOf(feature);
        if (targets.isEmpty()) {
            return query.matches(ModelQueryTarget.of(feature));
        }
        return targets.stream().anyMatch(query::matches);
    }
}
