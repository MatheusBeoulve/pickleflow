package io.pickleflow.gherkin.value;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterpolatorTest {

    private static final String TEXT = """
            # extended: true
            @Environment("${env.target:staging}")
            Feature: Checkout

              Background:
                Given the gateway "${gateway.url:https://sandbox}"

              @Timeout("#{#limit}") @Owner(team = "${team}", members = ["${lead}", "x"]) @Retry(maxAttempts = "#{#missing}")
              Scenario: Pays
                Given a cart for "#{#scenario.name}" in "#{#feature.name}"
                And the items:
                  | sku     | price      |
                  | ${sku}  | #{#price}  |
                When paying with:
                  \"\"\"json
                  {"currency": "${currency:USD}"}
                  \"\"\"

              Rule: Refunds

                Scenario Outline: Refunds <amount>
                  Given a refund in "#{#rule.name}"

                  Examples:
                    | amount   |
                    | ${refund} |
            """;

    private static final Map<String, Object> VARIABLES = Map.of(
            "limit", 60, "team", "core", "lead", "ana", "sku", "SUB-1", "price", "9.99", "refund", "5");

    private static  <T> Optional<T> engine(String expression, ExpressionContext context, Class<T> clazz) {
            Object raw = switch (expression.strip()) {
                case "#scenario.name" -> context.variable("scenario").map(s -> ((Scenario) s).name()).orElse(null);
                case "#feature.name" -> context.variable("feature").map(f -> ((Feature) f).name()).orElse(null);
                case "#rule.name" -> context.variable("rule").map(r -> ((Rule) r).name()).orElse(null);
                case "#limit" -> context.variable("limit").orElse(null);
                case "#price" -> context.variable("price").orElse(null);
                case "#status" -> context.variable("status").orElse(null);
                case "#missing" -> null;
                default -> null;
            };
            return Optional.ofNullable(raw).map(clazz::cast);
        }

    private static ExpressionContext contextOf(Map<String, Object> vars) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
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
    }

    @Test
    void resolvesEveryValueOfAFeatureWithItsElementsAsVariables() {
        Gherkin gherkin = DefaultGherkin.builder().expressions(InterpolatorTest::engine).build();
        Feature feature = gherkin.interpolator().resolve(gherkin.parse(TEXT, null).get(0), contextOf(VARIABLES));

        assertThat(feature.tags()).containsExactly(Tag.of("Environment", "staging"));
        assertThat(feature.background().steps().get(0).text()).isEqualTo("the gateway \"https://sandbox\"");

        Scenario pays = feature.scenarios().get(0);
        assertThat(pays.tags()).containsExactly(
                Tag.of("Timeout", 60),
                Tag.of("Owner", Map.of("team", "core", "members", List.of("ana", "x"))),
                Tag.of("Retry"));
        List<StepNode> steps = pays.steps();
        assertThat(steps.get(0).text()).isEqualTo("a cart for \"Pays\" in \"Checkout\"");
        assertThat(steps.get(1).dataTable().rows()).containsExactly(List.of("sku", "price"), List.of("SUB-1", "9.99"));
        assertThat(steps.get(2).docString().content()).isEqualTo("{\"currency\": \"USD\"}");

        Scenario refunds = feature.rules().get(0).scenarios().get(0);
        assertThat(refunds.name()).isEqualTo("Refunds <amount>");
        assertThat(refunds.steps().get(0).text()).isEqualTo("a refund in \"Refunds\"");
        assertThat(refunds.examples().get(0).rows()).containsExactly(List.of("5"));
    }

    @Test
    void leavesFeaturesWithoutValuesAsTheyWere() {
        Gherkin gherkin = DefaultGherkin.standard();
        Feature feature = gherkin.parse("Feature: Plain\n  Scenario: Same\n    Given nothing dynamic\n", null).get(0);
        assertThat(gherkin.interpolator().resolve(feature, contextOf(Map.of()))).isEqualTo(feature);
    }

    @Test
    void resolvesBackgroundNamesAndStatusVariable() {
        Gherkin gherkin = DefaultGherkin.builder().expressions(InterpolatorTest::engine).build();
        ExpressionContext context = contextOf(Map.of("env", "staging", "status", "FAILED"));
        Feature parsed = gherkin.parse("""
                Feature: Orders

                  Background: Setup in ${env}
                    Given running in "#{#feature.name}"

                  Rule: Refunds
                    Background: Rule setup in #{#feature.name}
                      Given rule "#{#rule.name}"

                    Scenario: Check status
                      Then status is "#{#status}" for "#{#scenario.name}"
                """, null).get(0);

        Feature resolved = gherkin.interpolator().resolve(parsed, context);
        assertThat(resolved.background().name()).isEqualTo("Setup in staging");
        assertThat(resolved.rules().get(0).background().name()).isEqualTo("Rule setup in Orders");

        Scenario scenario = parsed.rules().get(0).scenarios().get(0);
        assertThat(gherkin.interpolator().steps(parsed, scenario, context)).extracting(StepNode::text).containsExactly(
                "running in \"Orders\"",
                "rule \"Refunds\"",
                "status is \"FAILED\" for \"Check status\"");
    }

    @Test
    void failsFastWhenExpressionHasNoConfiguredEngine() {
        Gherkin gherkin = DefaultGherkin.standard();
        assertThatThrownBy(() -> gherkin.interpolator().resolve("id=#{1 + 1}", contextOf(Map.of())))
                .isInstanceOf(ExpressionException.class)
                .hasMessageContaining("ExpressionEngine");
    }

    @Test
    void refusesPlaceholdersNestedPastTheLimitInsteadOfOverflowing() {
        DefaultInterpolator interpolator = DefaultInterpolator.standard();
        ExpressionContext context = contextOf(Map.of("a", "A"));
        int limit = DefaultInterpolator.MAX_NESTING;

        assertThat(interpolator.resolve("${x:".repeat(limit) + "d" + "}".repeat(limit), context)).isEqualTo("d");
        assertThat(interpolator.value("${x:".repeat(limit - 1) + "${a}" + "}".repeat(limit - 1), context))
                .isEqualTo("A");
        for (String deep : List.of("${x:".repeat(limit + 1) + "d" + "}".repeat(limit + 1),
                "${".repeat(50_000) + "a" + "}".repeat(50_000), "${x:".repeat(50_000) + "d" + "}".repeat(50_000))) {
            assertThatThrownBy(() -> interpolator.resolve(deep, context)).isInstanceOf(ExpressionException.class)
                    .hasMessage("Placeholders and expressions nest more than " + limit + " deep");
            assertThatThrownBy(() -> interpolator.value(deep, context)).isInstanceOf(ExpressionException.class);
        }
    }
}
