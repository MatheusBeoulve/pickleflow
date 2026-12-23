package io.github.pickleflow.runner.core;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NodeQueryFilterTest {

    @Test
    void matchesBrokenFeatureLeavesOutlinesRulesOwnTagsAndScenarioSteps() {
        Tag featureTag = new Tag("payments", Map.of(), 1, 1);
        Tag ruleTag = new Tag("cards", Map.of(), 3, 3);
        Tag scenarioTag = new Tag("smoke", Map.of(), 5, 5);

        Leaf brokenFeature = new Leaf(
                new Descriptor("broken.feature:1", Descriptor.Kind.FEATURE, "Broken Billing", "feature",
                        null, Location.UNKNOWN, List.of(featureTag)),
                List.of(), List.of(), List.of(), l -> {});

        Leaf step = new Leaf(
                new Descriptor("shop.feature:6", Descriptor.Kind.STEP, "user pays by card", "When",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), l -> {});

        Container scenarioWithSteps = new Container(
                new Descriptor("shop.feature:5", Descriptor.Kind.SCENARIO, "Card checkout", "scenario",
                        null, Location.UNKNOWN, List.of(featureTag, ruleTag, scenarioTag)),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));

        Leaf outlineRow = new Leaf(
                new Descriptor("shop.feature:12", Descriptor.Kind.SCENARIO, "Row 1", "scenario",
                        null, Location.UNKNOWN, List.of(featureTag, ruleTag)),
                List.of(), List.of(), List.of(), l -> {});

        Container examples = new Container(
                new Descriptor("shop.feature:10", Descriptor.Kind.EXAMPLES, "Rows", "examples",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(outlineRow));

        Container outline = new Container(
                new Descriptor("shop.feature:9", Descriptor.Kind.OUTLINE, "Outline", "outline",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(examples));

        Container rule = new Container(
                new Descriptor("shop.feature:3", Descriptor.Kind.RULE, "Card Rules", "rule",
                        null, Location.UNKNOWN, List.of(featureTag, ruleTag)),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(scenarioWithSteps, outline));

        // Rule with fewer tags than inherited prefix exercises stripPrefix guard
        Leaf orphanScenario = new Leaf(
                new Descriptor("shop.feature:20", Descriptor.Kind.SCENARIO, "Orphan", "scenario",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), l -> {});
        Container shortTagRule = new Container(
                new Descriptor("shop.feature:19", Descriptor.Kind.RULE, "Short Rule", "rule",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(orphanScenario));

        Container shopFeature = new Container(
                new Descriptor("shop.feature:1", Descriptor.Kind.FEATURE, "Shop", "feature",
                        null, Location.UNKNOWN, List.of(featureTag)),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(rule, shortTagRule));

        Container runPlan = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "Run", "run", null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(brokenFeature, shopFeature));

        Set<String> byTag = NodeQueryFilter.matchingIds(runPlan, Queries.parse("@payments and @cards and @smoke"));
        assertThat(byTag).containsExactly("shop.feature:5");

        Set<String> brokenMatches = NodeQueryFilter.matchingIds(runPlan, Queries.parse("@payments"));
        assertThat(brokenMatches).contains("broken.feature:1", "shop.feature:5", "shop.feature:12");

        Set<String> byStepText = NodeQueryFilter.matchingIds(runPlan, Queries.parse("step:\"*pays by card*\""));
        assertThat(byStepText).containsExactly("shop.feature:5");

        Set<String> outlinesOnly = NodeQueryFilter.matchingIds(runPlan, Queries.parse("is:outline"));
        assertThat(outlinesOnly).containsExactly("shop.feature:12");

        Set<String> noMatches = NodeQueryFilter.matchingIds(runPlan, Queries.parse("@nonexistent"));
        assertThat(noMatches).isEmpty();
    }

    @Test
    void matchesStepTextWithoutDuplicatingKeywordPrefix() {
        Leaf step = new Leaf(
                new Descriptor("shop.feature:6", Descriptor.Kind.STEP, "When the user pays by card", null,
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), l -> {});
        Container scenario = new Container(
                new Descriptor("shop.feature:5", Descriptor.Kind.SCENARIO, "Checkout", "scenario",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));
        Container feature = new Container(
                new Descriptor("shop.feature:1", Descriptor.Kind.FEATURE, "Shop", "feature",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "Run", "run", null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        assertThat(NodeQueryFilter.matchingIds(run, Queries.parse("step:\"the user pays*\"")))
                .containsExactly("shop.feature:5");
    }
}
