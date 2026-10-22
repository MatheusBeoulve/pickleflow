package io.pickleflow.gherkin.api.query;

import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryExpressionTest {

    /** Target over a model. */
    static final class StubQueryTarget implements QueryTarget {
        private final Feature feature;
        private final Rule rule;
        private final Scenario scenario;

        StubQueryTarget(Feature feature, Rule rule, Scenario scenario) {
            this.feature = feature;
            this.rule = rule;
            this.scenario = scenario;
        }

        static StubQueryTarget forScenario(String... scenarioTags) {
            Scenario scenario = Scenario.builder().name("Scenario").tags(tagList(scenarioTags)).build();
            return new StubQueryTarget(Feature.builder().name("Feature").addScenario(scenario).build(), null, scenario);
        }

        @Override public Feature feature() { return feature; }
        @Override public Optional<Rule> rule() { return Optional.ofNullable(rule); }
        @Override public Optional<Scenario> scenario() { return Optional.ofNullable(scenario); }
        @Override public List<Tag> tags() { return EffectiveTags.of(feature, rule, scenario); }

    }

    private static List<Tag> tagList(String... names) {
        return java.util.Arrays.stream(names).map(Tag::of).toList();
    }

    @Test
    @DisplayName("QueryExpression.all() matches any target unconditionally")
    void allMatchesAnyTarget() {
        QueryExpression all = QueryExpression.all();
        assertThat(all.isAll()).isTrue();
        assertThat(all.matches(StubQueryTarget.forScenario())).isTrue();
        assertThat(all.asString()).isEqualTo("*");
    }

    @Test
    @DisplayName("QueryExpression.tag() matches the tag at any level, ignoring case and the leading @")
    void tagMatchingAcrossLevels() {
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
        for (String name : List.of("@featureTag", "ruleTag", "@SCENARIOTAG", "examplesTag")) {
            assertThat(QueryExpression.tag(name).matches(target)).as(name).isTrue();
        }
        assertThat(QueryExpression.tag("missing").matches(target)).isFalse();
        assertThat(QueryExpression.tag("@smoke").asString()).isEqualTo("@smoke");
    }

    @Test
    @DisplayName("QueryExpression composition with and(), or(), not()")
    void compositionAndOrNot() {
        QueryExpression query = QueryExpression.tag("smoke")
                .and(QueryExpression.tag("fast"))
                .and(QueryExpression.not(QueryExpression.tag("slow")));

        assertThat(query.matches(StubQueryTarget.forScenario("smoke", "fast"))).isTrue();
        assertThat(query.matches(StubQueryTarget.forScenario("smoke", "fast", "slow"))).isFalse();

        QueryExpression either = QueryExpression.tag("a").or(QueryExpression.tag("b"));
        assertThat(either.matches(StubQueryTarget.forScenario("b"))).isTrue();
        assertThat(either.matches(StubQueryTarget.forScenario("c"))).isFalse();
    }

    @Test
    @DisplayName("Combinators simplify around all(), cancel double negation and compare structurally")
    void combinatorAlgebra() {
        QueryExpression smoke = QueryExpression.tag("smoke");

        assertThat(smoke.and(QueryExpression.all())).isSameAs(smoke);
        assertThat(QueryExpression.all().and(smoke)).isSameAs(smoke);
        assertThat(smoke.or(QueryExpression.all()).isAll()).isTrue();
        assertThat(smoke.not().not()).isEqualTo(smoke);
        assertThat(QueryExpression.tag("a").and(QueryExpression.tag("@a")))
                .isEqualTo(QueryExpression.tag("a").and(QueryExpression.tag("a")));
        assertThatThrownBy(() -> smoke.and(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> QueryExpression.not(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> QueryExpression.tag(" @ ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> QueryExpression.tag("invalid/name")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> QueryExpression.tag("a b")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("asString renders query text, combinators with parentheses")
    void asStringRendering() {
        assertThat(QueryExpression.all().not().asString()).isEqualTo("not (*)");
        assertThat(QueryExpression.all().not().matches(StubQueryTarget.forScenario())).isFalse();
        assertThat(QueryExpression.tag("a").and(QueryExpression.tag("b").or(QueryExpression.tag("c"))).asString())
                .isEqualTo("(@a and (@b or @c))");
    }

    @Test
    @DisplayName("Query text is parsed by the parser it is resolved with, inside combinations too")
    void textIsParsedWhenResolved() {
        QueryExpression query = QueryExpression.text("@smoke").and(QueryExpression.tag("fast"));
        Function<String, QueryExpression> parser = QueryExpression::tag;

        assertThat(query.asString()).isEqualTo("(@smoke and @fast)");
        assertThatThrownBy(() -> query.matches(StubQueryTarget.forScenario("smoke", "fast")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'@smoke' is not parsed");

        QueryExpression resolved = query.resolve(parser);
        assertThat(resolved.matches(StubQueryTarget.forScenario("smoke", "fast"))).isTrue();
        assertThat(resolved.matches(StubQueryTarget.forScenario("smoke"))).isFalse();
        assertThat(QueryExpression.text("@a").not().resolve(parser).matches(StubQueryTarget.forScenario("b"))).isTrue();

        QueryExpression typed = QueryExpression.tag("smoke");
        assertThat(typed.resolve(parser)).isSameAs(typed);
        assertThat(QueryExpression.text("  ").isAll()).isTrue();
        assertThat(QueryExpression.text(null).isAll()).isTrue();
    }

    @Test
    @DisplayName("Resolving fails when the parser rejects the text or reads none of it")
    void resolvingRejectedText() {
        assertThatThrownBy(() -> QueryExpression.text("@smoke and").resolve(text -> {
            throw new IllegalStateException("unexpected end");
        })).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid query '@smoke and': unexpected end");
        assertThatThrownBy(() -> QueryExpression.text("@smoke").resolve(text -> null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No query parser reads the query '@smoke'");
    }
}
