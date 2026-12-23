package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.edit.GherkinDocument.ScenarioMatch;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.query.Queries;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GherkinDocument#matchingScenarios} reads the syntax tree, so it also works on broken text; on valid text it
 * must find exactly the scenarios a query finds in the parsed model.
 */
class DocumentQueriesTest {

    private static final String TEXT = """
            # extended: true
            @commerce @Priority(2)
            Feature: Checkout
              Background: Catalog
                Given a catalog

              @smoke @Retry(maxAttempts = 3)
              Scenario: Pay by card
                Given a cart
                  | item | qty |
                  | book | 1   |
                When the customer pays
                  ```json
                  {"method": "card"}
                  ```

              @slow
              Scenario Outline: Pay <count> items
                Given <count> items

                @bulk
                Examples: Many
                  | count |
                  | 10    |
                  | 20    |

              @Environments("staging")
              Rule: Refunds
                Background:
                  Given refunds are on

                @smoke @Priority(1)
                Scenario: Refund a card payment
                  When the customer asks for a refund
                  Then the money goes back

            Feature: Audit
              Scenario: Token validation
                When the token is checked
            """;

    private static final GherkinDocument DOCUMENT = GherkinDocument.parse(TEXT);
    private static final List<Feature> FEATURES = DefaultGherkin.standard().parse(TEXT, null);

    @ParameterizedTest
    @ValueSource(strings = {
        "*",
        "@smoke",
        "@commerce and not @slow",
        "@bulk",
        "@Environments",
        "@Priority >= 2",
        "@Priority = 1",
        "@Retry(maxAttempts > 2)",
        "is:outline",
        "not is:outline",
        "feature:Audit",
        "rule:Refunds",
        "scenario:Pay*",
        "step:\"*refund*\"",
        "Checkout",
        "\"Refund*\"",
        "@smoke or feature:Audit",
    })
    void findsWhatTheParsedModelFinds(String query) {
        List<String> expected = Queries.filterScenarios(FEATURES, query).stream().map(Scenario::name).toList();
        assertThat(names(DOCUMENT.matchingScenarios(query))).as(query).isEqualTo(expected);
    }

    @Test
    void givesEachMatchItsFeatureRuleAndScenario() {
        assertThat(DOCUMENT.matchingScenarios("@smoke")).containsExactly(
                new ScenarioMatch(0, -1, 0), new ScenarioMatch(0, 0, 0));
        assertThat(DOCUMENT.matchingScenarios("feature:Audit")).containsExactly(new ScenarioMatch(1, -1, 0));
        assertThat(DOCUMENT.matchingScenarios("@missing")).isEmpty();
    }

    @Test
    void stillFindsScenariosInBrokenText() {
        String broken = """
                Feature: Broken
                  @smoke @
                  Scenario: Still found
                    Given a step
                      | an unclosed row
                  Scenario: Also here
                    Given another
                """;
        GherkinDocument document = GherkinDocument.parse(broken);

        assertThat(document.matchingScenarios("@smoke")).containsExactly(new ScenarioMatch(0, -1, 0));
        assertThat(document.matchingScenarios("scenario:\"Also here\"")).containsExactly(new ScenarioMatch(0, -1, 1));
    }

    private static List<String> names(List<ScenarioMatch> matches) {
        List<String> names = new ArrayList<>();
        for (ScenarioMatch match : matches) {
            Feature feature = FEATURES.get(match.featureIndex());
            names.add(match.inRule()
                    ? feature.rules().get(match.ruleIndex()).scenarios().get(match.scenarioIndex()).name()
                    : feature.scenarios().get(match.scenarioIndex()).name());
        }
        return names;
    }
}
