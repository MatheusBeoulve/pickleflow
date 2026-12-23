package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.gherkin.model.query.SampleFeatures.AUDIT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.CHECKOUT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.FEATURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeatureQueryTest {

    @Test
    void filtersByStructureAndText() {
        assertThat(FeatureQuery.from(FEATURES).isExtended().hasRules().hasBackground().taggedWith("@commerce").find())
                .extracting(Feature::name).containsExactly("Checkout Processing");
        assertThat(FeatureQuery.from(FEATURES).nameContains("AUDIT").count()).isEqualTo(1);
        assertThat(FeatureQuery.from(FEATURES).nameMatches("Security.*").exists()).isTrue();
        assertThat(FeatureQuery.from(FEATURES).hasScenarioCount(2, 2).find())
                .extracting(Feature::name).containsExactly("Checkout Processing");
        assertThatThrownBy(() -> FeatureQuery.from(FEATURES).hasScenarioCount(3, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void filtersByTheFeaturesOwnTags() {
        assertThat(FeatureQuery.from(FEATURES).taggedWith("Priority", 2).count()).isEqualTo(1);
        assertThat(FeatureQuery.from(FEATURES).taggedWith("Priority", "2.0").count()).isEqualTo(1);
        // @smoke is on scenarios only
        assertThat(FeatureQuery.from(FEATURES).taggedWith("smoke").exists()).isFalse();
        assertThat(FeatureQuery.from(FEATURES).taggedWithAny("security", "missing").count()).isEqualTo(1);
        assertThat(FeatureQuery.from(FEATURES).taggedWithAll("commerce", "Priority").count()).isEqualTo(1);
        assertThat(FeatureQuery.from(FEATURES).withoutTag("commerce").find())
                .extracting(Feature::name).containsExactly("Security Audit");
        assertThat(FeatureQuery.from(FEATURES).whereTag("Priority").attributeGreaterThan("value", 1).count())
                .isEqualTo(1);
    }

    @Test
    void filtersByScenariosThroughQueries() {
        assertThat(FeatureQuery.from(FEATURES).where("@slow").find())
                .extracting(Feature::name).containsExactly("Checkout Processing");
        assertThat(FeatureQuery.from(FEATURES).where(Queries.parse("@smoke")).count()).isEqualTo(2);
        assertThat(FeatureQuery.from(FEATURES).withScenariosMatching(s -> s.name().startsWith("Token")).find())
                .extracting(Feature::name).containsExactly("Security Audit");
    }

    @Test
    void eachFilterReturnsANewQuerySoOneQueryCanStartSeveralChains() {
        FeatureQuery all = FeatureQuery.from(FEATURES);
        FeatureQuery commerce = all.taggedWith("commerce");
        FeatureQuery security = all.taggedWith("security");

        assertThat(commerce).isNotSameAs(all);
        assertThat(commerce.find()).containsExactly(CHECKOUT);
        assertThat(security.find()).containsExactly(AUDIT);
        assertThat(all.count()).as("the start of both chains keeps no filter").isEqualTo(2);
        assertThat(all.whereTag("Priority").hasValue(2).find()).containsExactly(CHECKOUT);
        assertThat(all.count()).as("a tag condition returns a new query too").isEqualTo(2);
    }

    @Test
    void filtersByPredicatesAndDescription() {
        Feature described = Feature.builder().name("Refunds").description("Money goes BACK to the customer").build();
        List<Feature> features = List.of(CHECKOUT, AUDIT, described);

        assertThat(FeatureQuery.from(features).taggedWith((Tag tag) -> tag.matchesName("security")).find())
                .containsExactly(AUDIT);
        assertThat(FeatureQuery.from(features).descriptionContains("back to").find()).containsExactly(described);
        assertThat(FeatureQuery.from(features).matching(feature -> feature.scenarios().isEmpty()).find())
                .containsExactly(described);
        assertThat(FeatureQuery.from(features).hasRules().findFirst()).contains(CHECKOUT);
        assertThat(FeatureQuery.from(features).nameContains("nothing").findFirst()).isEmpty();
        assertThat(FeatureQuery.from(features).hasBackground().stream()).containsExactly(CHECKOUT);
    }

    @Test
    void scenarioCountsMustBeARange() {
        assertThat(FeatureQuery.from(FEATURES).hasScenarioCount(0, 1).find()).containsExactly(AUDIT);
        assertThatThrownBy(() -> FeatureQuery.from(FEATURES).hasScenarioCount(-1, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("min");
    }
}
