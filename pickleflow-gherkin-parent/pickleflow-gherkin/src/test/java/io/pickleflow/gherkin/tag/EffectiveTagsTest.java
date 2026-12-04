package io.pickleflow.gherkin.tag;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.Outlines;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class EffectiveTagsTest {

    private static final ExpressionContext EMPTY_CONTEXT = new ExpressionContext() {
        @Override
        public Optional<Object> variable(String name) {
            return Optional.empty();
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

    private static final Feature FEATURE = DefaultGherkin.standard().parse("""
            # extended: true
            @Domain("Billing")
            Feature: Pricing

              @RuleTag("Discounts")
              Rule: Discounts stack

                @Smoke @Issue("1") @Issue("2")
                Scenario Outline: Discount for <kind>
                  Then the total is <total>

                  @FromExamples
                  Examples:
                    | kind   | total |
                    | member | 90    |
            """, null).get(0);

    private static final Scenario OUTLINE = FEATURE.rules().get(0).scenarios().get(0);

    @Test
    void combinesEveryLevelOutermostFirst() {
        assertThat(EffectiveTags.of(FEATURE, OUTLINE)).extracting(Tag::nameWithoutPrefix)
                .containsExactly("Domain", "RuleTag", "Smoke", "Issue", "Issue", "FromExamples");
        assertThat(EffectiveTags.levels(FEATURE, FEATURE.rules().get(0), OUTLINE)).extracting(List::size)
                .containsExactly(1, 3, 1, 1);
        assertThat(EffectiveTags.of(FEATURE, null, null)).extracting(Tag::nameWithoutPrefix).containsExactly("Domain");
    }

    @Test
    void letsQueriesMatchInheritedTags() {
        List<Feature> features = List.of(FEATURE);
        for (String query : List.of("@Domain", "@RuleTag", "@FromExamples", "@Issue", "@Issue(\"2\")", "@Smoke AND @Issue")) {
            assertThat(DefaultGherkin.standard().scenarios(features, query)).as(query).hasSize(1);
        }
        assertThat(DefaultGherkin.standard().scenarios(features, "@Issue(\"3\")")).isEmpty();
    }

    @Test
    void examplesTagsOverrideScenarioRuleAndFeatureBeforeAndAfterExpansion() {
        Gherkin gherkin = DefaultGherkin.standard();
        Feature feature = gherkin.parse("""
                # extended: true
                @Priority(3)
                Feature: Overrides

                  @Priority(2)
                  Scenario Outline: Run <kind>
                    Given <kind>

                    @Priority(1)
                    Examples:
                      | kind |
                      | card |
                """, null).get(0);
        Feature expanded = Outlines.expand(feature);
        Feature resolved = gherkin.interpolator().resolve(expanded, EMPTY_CONTEXT);

        for (Feature candidate : List.of(feature, expanded, resolved)) {
            Scenario scenario = candidate.scenarios().get(0);
            assertThat(EffectiveTags.levels(candidate, null, scenario)).extracting(List::size)
                    .containsExactly(1, 1, 1);
            assertThat(EffectiveTags.levels(candidate, null, scenario).get(0))
                    .extracting(Tag::nameWithoutPrefix)
                    .containsExactly("Priority");
        }
        assertThat(gherkin.scenarios(List.of(feature), "@Priority = 1")).hasSize(1);
        assertThat(gherkin.scenarios(List.of(expanded), "@Priority = 1")).hasSize(1);
        assertThat(gherkin.scenarios(List.of(resolved), "@Priority = 1")).hasSize(1);
        assertThat(gherkin.scenarios(List.of(expanded), "@Priority = 2")).isEmpty();
        assertThat(gherkin.scenarios(List.of(resolved), "@Priority = 2")).isEmpty();
    }

    @Test
    void kindQueriesMatchIdenticallyBeforeAndAfterOutlineExpansion() {
        Gherkin gherkin = DefaultGherkin.standard();
        Feature feature = gherkin.parse("""
                Feature: Kinds

                  Scenario: Plain
                    Given a plain step

                  Scenario Outline: Param <x>
                    Given <x>
                    Examples:
                      | x |
                      | 1 |
                """, null).get(0);
        Feature expanded = gherkin.expand(feature);

        assertThat(gherkin.scenarios(List.of(feature), "is:outline")).extracting(Scenario::name)
                .containsExactly("Param <x>");
        assertThat(gherkin.scenarios(List.of(expanded), "is:outline")).extracting(Scenario::name)
                .containsExactly("Param 1");
        assertThat(gherkin.scenarios(List.of(feature), "is:scenario")).extracting(Scenario::name)
                .containsExactly("Plain");
        assertThat(gherkin.scenarios(List.of(expanded), "is:scenario")).extracting(Scenario::name)
                .containsExactly("Plain");
    }
}
