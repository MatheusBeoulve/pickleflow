package io.pickleflow.gherkin;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.GherkinSyntaxException;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.parser.GherkinParser;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Every element read from a file knows its line and column, the first character of its keyword, tag or row. */
class LocationsTest {

    private static final URI SOURCE = URI.create("file:/specs/checkout.feature");

    private static final String TEXT = """
            # extended: true
            @Epic("Payments")   @smoke
            Feature: Checkout

              Background:
                Given a cart

              @Owner(team = "core",
                     lead = { name = "ana" })
              Rule: Refunds

            \tScenario Outline: Refund <amount>
            \t  * a refund of <amount>
                    | k |
                    | v |

                  @Rows
                  Examples:
                    | amount |
                    | 5      |
                    | 7      |
            """;

    private final Feature feature = new GherkinParser().read(TEXT, SOURCE).get(0);

    @Test
    void locatesEveryElement() {
        Rule rule = feature.rules().get(0);
        Scenario outline = rule.scenarios().get(0);
        Examples examples = outline.examples().get(0);
        StepNode step = outline.steps().get(0);

        assertThat(feature.location()).isEqualTo(new Location(3, 1));
        assertThat(feature.background().location()).isEqualTo(new Location(5, 3));
        assertThat(feature.background().steps().get(0).location()).isEqualTo(new Location(6, 5));
        assertThat(rule.location()).isEqualTo(new Location(10, 3));
        assertThat(outline.location()).isEqualTo(new Location(12, 2));
        assertThat(step.location()).isEqualTo(new Location(13, 4));
        assertThat(examples.location()).isEqualTo(new Location(18, 7));
        assertThat(examples.rowLocations()).containsExactly(new Location(20, 9), new Location(21, 9));
        assertThat(examples.rowLocation(1)).isEqualTo(new Location(21, 9));
    }

    @Test
    void locatesTags() {
        assertThat(feature.tags()).extracting(Tag::location).containsExactly(new Location(2, 1), new Location(2, 21));
        Tag owner = feature.rules().get(0).tags().get(0);
        assertThat(owner.location()).isEqualTo(new Location(8, 3));
        assertThat(owner.attribute("lead")).contains(Map.of("name", "ana"));
        assertThat(feature.rules().get(0).scenarios().get(0).examples().get(0).tags().get(0).location())
                .isEqualTo(new Location(17, 7));

        Feature plain = new GherkinParser().read("  @a   @b\nFeature: x\n").get(0);
        assertThat(plain.tags()).extracting(Tag::location).containsExactly(new Location(1, 3), new Location(1, 8));
    }

    @Test
    void recordsTheSourceOfRulesAndExamples() {
        Rule rule = feature.rules().get(0);
        assertThat(rule.sourceUri()).isEqualTo(SOURCE);
        assertThat(rule.scenarios().get(0).examples().get(0).sourceUri()).isEqualTo(SOURCE);
    }

    @Test
    void locatesSyntaxErrors() {
        assertThatThrownBy(() -> new GherkinParser().read("# extended: true\n  @Ok @Bad(x = )\nFeature: x\n"))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> {
                    assertThat(e.line()).isEqualTo(2);
                    assertThat(e.column()).isEqualTo(16);
                });
        assertThatThrownBy(() -> new GherkinParser().read("Feature: x\n  Scenario: y\n    Given z\n  Background:\n"))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> assertThat(e.line()).isEqualTo(4));
        assertThatThrownBy(() -> new GherkinParser().read("    Given orphan\n"))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> {
                    assertThat(e.line()).isEqualTo(1);
                    assertThat(e.column()).isEqualTo(5);
                });
    }

    @Test
    void knowsNoPositionForElementsBuiltInCode() {
        Tag built = Tag.of("Epic", "Payments");
        assertThat(built.location()).isEqualTo(Location.UNKNOWN);
        assertThat(built.location().isKnown()).isFalse();
        assertThat(StepNode.given("x").column()).isZero();
        assertThat(Examples.builder().headers("a").addRow("1").build().rowLocation(0)).isEqualTo(Location.UNKNOWN);
        assertThat(feature.tags().get(0)).isEqualTo(built).hasSameHashCodeAs(built);
        assertThatThrownBy(() -> new Location(-1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Examples.builder().headers("a").addRow("1").rowLocations(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsPositionsThroughExpansionAndResolution() {
        Gherkin gherkin = DefaultGherkin.standard();
        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return "x".equals(name) ? Optional.of("1") : Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
        Feature resolved = gherkin.interpolator().resolve(gherkin.expand(feature), context);
        List<Scenario> refunds = resolved.rules().get(0).scenarios();

        assertThat(refunds).extracting(Scenario::location).containsExactly(new Location(20, 9), new Location(21, 9));
        assertThat(refunds).extracting(scenario -> scenario.origin().number()).containsExactly(1, 2);
        assertThat(refunds.get(0).steps().get(0).location()).isEqualTo(new Location(13, 4));
        assertThat(resolved.tags()).extracting(Tag::location).containsExactly(new Location(2, 1), new Location(2, 21));
        assertThat(refunds.get(0).tags()).extracting(Tag::location).containsExactly(new Location(17, 7));
    }
}
