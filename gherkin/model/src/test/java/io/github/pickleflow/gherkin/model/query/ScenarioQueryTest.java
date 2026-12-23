package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import static io.github.pickleflow.gherkin.model.query.SampleFeatures.AUDIT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.CARD_PAYMENT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.CHECKOUT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.FEATURES;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.TOKEN_VALIDATION;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.VOLUME_PRICING;
import static org.assertj.core.api.Assertions.assertThat;

class ScenarioQueryTest {

    @Test
    void seesTagsInheritedFromRuleAndFeature() {
        assertThat(ScenarioQuery.from(FEATURES).taggedWith("@commerce").find()).extracting(Scenario::name)
                .containsExactly("Complete card payment", "Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).taggedWith("Environments").find()).extracting(Scenario::name)
                .containsExactly("Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).taggedWith("bulk").find()).extracting(Scenario::name)
                .containsExactly("Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).withoutTag("commerce").find()).extracting(Scenario::name)
                .containsExactly("Token validation");
    }

    @Test
    void comparesValuesAtTheNearestLevel() {
        // Volume pricing's own @Priority(1) overrides the feature's @Priority(2)
        assertThat(ScenarioQuery.from(FEATURES).taggedWith("Priority", 2).find()).extracting(Scenario::name)
                .containsExactly("Complete card payment");
        assertThat(ScenarioQuery.from(FEATURES).whereTag("Priority").hasValue(2).find()).extracting(Scenario::name)
                .containsExactly("Complete card payment");
        assertThat(ScenarioQuery.from(FEATURES).whereTag("Priority").hasValue(1).find()).extracting(Scenario::name)
                .containsExactly("Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).whereTag("Retry").attributeGreaterThan("maxAttempts", 2).find())
                .extracting(Scenario::name).containsExactly("Complete card payment");
        assertThat(ScenarioQuery.from(FEATURES).whereTag("Retry").attributeMatches("reason", "^gate").count())
                .isEqualTo(1);
        assertThat(ScenarioQuery.from(FEATURES).whereTag("Retry").hasAttribute("maxAttempts", "3").count())
                .isEqualTo(1);
    }

    @Test
    void filtersByStructureAndQuery() {
        assertThat(ScenarioQuery.from(FEATURES).outlines().taggedWith("@slow").findFirst())
                .map(Scenario::name).contains("Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).regular().count()).isEqualTo(2);
        assertThat(ScenarioQuery.from(FEATURES).inRule().find()).extracting(Scenario::name)
                .containsExactly("Volume pricing");
        assertThat(ScenarioQuery.from(FEATURES).withStepCount(2, 5).find()).extracting(Scenario::name)
                .containsExactly("Complete card payment");
        assertThat(ScenarioQuery.from(FEATURES).withStepMatching(step -> step.text().contains("token")).count())
                .isEqualTo(1);
        assertThat(ScenarioQuery.from(FEATURES).where("is:outline or feature:Security*").find())
                .extracting(Scenario::name).containsExactly("Volume pricing", "Token validation");
    }

    @Test
    void groupsMatchesByFeature() {
        assertThat(ScenarioQuery.from(FEATURES).taggedWith("smoke").groupByFeature())
                .containsOnlyKeys(CHECKOUT, AUDIT)
                .hasEntrySatisfying(CHECKOUT, scenarios -> assertThat(scenarios).extracting(Scenario::name)
                        .containsExactly("Complete card payment"));
    }

    @Test
    void eachFilterReturnsANewQuerySoOneQueryCanStartSeveralChains() {
        ScenarioQuery all = ScenarioQuery.from(FEATURES);
        ScenarioQuery smoke = all.taggedWith("smoke");
        ScenarioQuery slow = all.taggedWith("slow");

        assertThat(smoke.find()).containsExactly(CARD_PAYMENT, TOKEN_VALIDATION);
        assertThat(slow.find()).containsExactly(VOLUME_PRICING);
        assertThat(smoke.inRule().exists()).isFalse();
        assertThat(smoke.count()).as("narrowing a query leaves it as it was").isEqualTo(2);
        assertThat(all.count()).isEqualTo(3);
    }

    @Test
    void filtersByTagSetsNamesAndPredicates() {
        assertThat(ScenarioQuery.from(FEATURES).taggedWithAny("slow", "security").find())
                .containsExactly(VOLUME_PRICING, TOKEN_VALIDATION);
        assertThat(ScenarioQuery.from(FEATURES).taggedWithAll("smoke", "commerce").find())
                .containsExactly(CARD_PAYMENT);
        assertThat(ScenarioQuery.from(FEATURES).taggedWith((Tag tag) -> tag.matchesName("bulk")).find())
                .as("an Examples tag is one of the scenario's").containsExactly(VOLUME_PRICING);
        assertThat(ScenarioQuery.from(FEATURES).nameContains("CARD").find()).containsExactly(CARD_PAYMENT);
        assertThat(ScenarioQuery.from(FEATURES).nameMatches("Token.*").find()).containsExactly(TOKEN_VALIDATION);
        assertThat(ScenarioQuery.from(FEATURES).nameMatches("Token").exists()).as("the whole name").isFalse();
        assertThat(ScenarioQuery.from(FEATURES).matching(scenario -> scenario.steps().size() == 1).find())
                .containsExactly(VOLUME_PRICING, TOKEN_VALIDATION);
    }

    @Test
    void queriesOneFeature() {
        assertThat(ScenarioQuery.from(AUDIT).find()).containsExactly(TOKEN_VALIDATION);
        assertThat(ScenarioQuery.from(CHECKOUT).taggedWith("smoke").exists()).isTrue();
    }
}
