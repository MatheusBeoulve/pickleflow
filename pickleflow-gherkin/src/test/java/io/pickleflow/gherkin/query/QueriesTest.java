package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QuerySyntaxException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.pickleflow.gherkin.query.SampleFeatures.AUDIT;
import static io.pickleflow.gherkin.query.SampleFeatures.CHECKOUT;
import static io.pickleflow.gherkin.query.SampleFeatures.FEATURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueriesTest {

    private static List<String> scenarioNames(String query) {
        return Queries.filterScenarios(FEATURES, query).stream().map(Scenario::name).toList();
    }

    @Test
    void filtersScenariosWithQueryLanguage() {
        assertThat(scenarioNames("@smoke and not @slow")).containsExactly("Complete card payment", "Token validation");
        assertThat(scenarioNames("@Priority >= 2 and feature:Checkout*")).containsExactly("Complete card payment");
        assertThat(scenarioNames("rule:Discount* and is:outline and step:*items*")).containsExactly("Volume pricing");
        assertThat(scenarioNames("file:**/checkout/** and scenario:\"Complete card payment\"")).containsExactly("Complete card payment");
        assertThat(scenarioNames("@bulk")).containsExactly("Volume pricing");
        assertThat(scenarioNames("@Environments = prod")).containsExactly("Volume pricing");
        assertThat(scenarioNames("")).hasSize(3);
    }

    @Test
    void resolvesQueryTextWithQueriesParse() {
        QueryExpression query = QueryExpression.text("@smoke and feature:Security*").resolve(Queries::parse);

        assertThat(Queries.filterScenarios(FEATURES, query)).extracting(Scenario::name)
                .containsExactly("Token validation");
        assertThatThrownBy(() -> QueryExpression.text("@smoke and").resolve(Queries::parse))
                .isInstanceOf(IllegalArgumentException.class)
                .hasRootCauseInstanceOf(QuerySyntaxException.class)
                .hasMessageContaining("Invalid query '@smoke and'");
    }

    @Test
    void filtersFeaturesDownToMatchingScenariosAndRules() {
        List<Feature> slow = Queries.filterFeatures(FEATURES, "@slow");

        assertThat(slow).singleElement().satisfies(feature -> {
            assertThat(feature.name()).isEqualTo("Checkout Processing");
            assertThat(feature.scenarios()).isEmpty();
            assertThat(feature.rules()).extracting(Rule::name).containsExactly("Discount Tiers");
            assertThat(feature.background()).isEqualTo(CHECKOUT.background());
        });

        List<Feature> smoke = Queries.filterFeatures(FEATURES, "@smoke");
        assertThat(smoke).extracting(Feature::name).containsExactly("Checkout Processing", "Security Audit");
        assertThat(smoke.getFirst().scenarios()).extracting(Scenario::name).containsExactly("Complete card payment");
        assertThat(smoke.getFirst().rules()).isEmpty();

        assertThat(Queries.filterFeatures(FEATURES, "@nothing")).isEmpty();
    }

    @Test
    void featureMatchesThroughOneOfItsScenarios() {
        assertThat(Queries.matches(CHECKOUT, Queries.parse("@slow"))).isTrue();
        assertThat(Queries.matches(AUDIT, Queries.parse("@slow"))).isFalse();
        // No single scenario is both @smoke and @slow
        assertThat(Queries.matches(CHECKOUT, Queries.parse("@smoke and @slow"))).isFalse();

        Feature empty = Feature.builder().name("Draft").addTag(Tag.of("wip")).build();
        assertThat(Queries.matches(empty, Queries.parse("@wip"))).isTrue();
        assertThat(Queries.filterFeatures(List.of(empty), "@wip")).containsExactly(empty);
        assertThat(Queries.filterFeatures(List.of(empty), "scenario:*")).isEmpty();
    }
}
