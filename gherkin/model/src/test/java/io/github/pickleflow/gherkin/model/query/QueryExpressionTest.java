package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryExpressionTest {

    /** Target over a model. */
    static final class StubQueryTarget implements QueryTarget {
        private final Feature feature;
        private final Rule rule;
        private final Scenario scenario;

        StubQueryTarget(Feature feature, @Nullable Rule rule, Scenario scenario) {
            this.feature = feature;
            this.rule = rule;
            this.scenario = scenario;
        }

        static StubQueryTarget forScenario(String... scenarioTags) {
            Scenario scenario = Scenario.builder().name("Scenario").tags(tagList(scenarioTags)).build();
            return new StubQueryTarget(Feature.builder().name("Feature").addScenario(scenario).build(), null, scenario);
        }

        @Override
        public Feature feature() {
            return feature;
        }

        @Override
        public Optional<Rule> rule() {
            return Optional.ofNullable(rule);
        }

        @Override
        public Optional<Scenario> scenario() {
            return Optional.ofNullable(scenario);
        }

        @Override
        public List<Tag> tags() {
            return EffectiveTags.of(feature, rule, scenario);
        }

    }

    private static List<Tag> tagList(String... names) {
        return Arrays.stream(names).map(Tag::of).toList();
    }

    /** Tag presence at any level, rendering as {@code @name}; the real one is {@code pickleflow-gherkin}'s. */
    private record HasTag(String name) implements QueryExpression {
        @Override
        public boolean matches(QueryTarget target) {
            return target.tags().stream().anyMatch(tag -> tag.matchesName(name));
        }

        @Override
        public String toString() {
            return "@" + name;
        }
    }

    private static QueryExpression tag(String name) {
        return new HasTag(name);
    }

    @Test
    @DisplayName("A query target reports the tags of every level, feature first")
    void targetTagsSpanEveryLevel() {
        Scenario scenario = Scenario.builder()
                .name("Outline")
                .addTag(Tag.of("scenarioTag"))
                .addExamples(Examples.builder().addTag(Tag.of("examplesTag")).headers("a").addRow("1").build())
                .build();
        Rule rule = Rule.builder().name("Rule").addTag(Tag.of("ruleTag")).addScenario(scenario).build();
        Feature feature = Feature.builder().name("Feature").addTag(Tag.of("featureTag")).addRule(rule).build();
        StubQueryTarget target = new StubQueryTarget(feature, rule, scenario);

        assertThat(target.tags()).extracting(Tag::name)
                .containsExactly("@featureTag", "@ruleTag", "@scenarioTag", "@examplesTag");
        assertThat(tag("ruleTag").matches(target)).isTrue();
        assertThat(tag("missing").matches(target)).isFalse();
    }

    @Test
    @DisplayName("QueryExpressions combine with and, or and not")
    void compositionAndOrNot() {
        QueryExpression query = QueryExpressions.and(
                QueryExpressions.and(tag("smoke"), tag("fast")),
                QueryExpressions.not(tag("slow")));

        assertThat(query.matches(StubQueryTarget.forScenario("smoke", "fast"))).isTrue();
        assertThat(query.matches(StubQueryTarget.forScenario("smoke", "fast", "slow"))).isFalse();

        QueryExpression either = QueryExpressions.or(tag("a"), tag("b"));
        assertThat(either.matches(StubQueryTarget.forScenario("b"))).isTrue();
        assertThat(either.matches(StubQueryTarget.forScenario("c"))).isFalse();
    }

    @Test
    @DisplayName("Combinations cancel double negation, compare structurally and reject null operands")
    void combinatorAlgebra() {
        QueryExpression smoke = tag("smoke");

        assertThat(QueryExpressions.not(QueryExpressions.not(smoke))).isSameAs(smoke);
        assertThat(QueryExpressions.and(tag("a"), tag("b"))).isEqualTo(QueryExpressions.and(tag("a"), tag("b")));
        assertThatThrownBy(() -> QueryExpressions.and(smoke, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> QueryExpressions.or(null, smoke)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> QueryExpressions.not(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Combinations render as query text with parentheses")
    void rendering() {
        assertThat(QueryExpressions.and(tag("a"), QueryExpressions.or(tag("b"), tag("c"))))
                .hasToString("(@a and (@b or @c))");
        assertThat(QueryExpressions.not(tag("a"))).hasToString("not (@a)");
    }
}
