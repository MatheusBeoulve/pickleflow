package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.api.query.QueryExpression;
import org.junit.jupiter.api.Test;

import static io.pickleflow.gherkin.query.SampleFeatures.FEATURES;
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
        assertThat(FeatureQuery.from(FEATURES).where(QueryExpression.tag("smoke")).count()).isEqualTo(2);
        assertThat(FeatureQuery.from(FEATURES).withScenariosMatching(s -> s.name().startsWith("Token")).find())
                .extracting(Feature::name).containsExactly("Security Audit");
    }
}
