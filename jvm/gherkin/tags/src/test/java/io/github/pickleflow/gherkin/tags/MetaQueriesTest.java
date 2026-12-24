package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QueryExpressions;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MetaQueriesTest {

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Smoke {}

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Priority {
        int value();
    }

    @Meta("Lento")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Slow {}

    @Slow
    @Retention(RetentionPolicy.RUNTIME)
    @interface ComposedSlow {}

    /** A scenario with {@code tags}, alone in its feature. */
    private static QueryTarget target(Tag... tags) {
        Scenario scenario = Scenario.builder().name("S").tags(List.of(tags)).build();
        Feature feature = Feature.builder().name("F").addScenario(scenario).build();
        return new QueryTarget() {
            @Override
            public Feature feature() {
                return feature;
            }

            @Override
            public Optional<Rule> rule() {
                return Optional.empty();
            }

            @Override
            public Optional<Scenario> scenario() {
                return Optional.of(scenario);
            }

            @Override
            public List<Tag> tags() {
                return EffectiveTags.of(feature, null, scenario);
            }
        };
    }

    @Test
    void matchesTagsThatBind() {
        assertThat(MetaQueries.has(Smoke.class).matches(target(Tag.of("Smoke")))).isTrue();
        assertThat(MetaQueries.has(Smoke.class).matches(target(Tag.of("smoke")))).isTrue();
        assertThat(MetaQueries.has(Slow.class).matches(target(Tag.of("Lento")))).isTrue();
        assertThat(MetaQueries.has(Priority.class).matches(target(Tag.of("Priority")))).isFalse();
    }

    @Test
    void evaluatesPredicatesOnTheBoundAnnotation() {
        QueryExpression high = MetaQueries.has(Priority.class, priority -> priority.value() >= 2);

        assertThat(high.matches(target(Tag.of("Priority", Map.of("value", 3))))).isTrue();
        assertThat(high.matches(target(Tag.of("Priority", Map.of("value", 1))))).isFalse();
        QueryExpression slow = target -> target.tags().stream().anyMatch(tag -> tag.matchesName("slow"));
        assertThat(QueryExpressions.and(high, QueryExpressions.not(slow))
                .matches(target(Tag.of("Priority", Map.of("value", 3)), Tag.of("slow")))).isFalse();
    }

    @Test
    void rendersTagsByTheirNames() {
        assertThat(MetaQueries.has(Smoke.class)).hasToString("@Smoke");
        assertThat(MetaQueries.has(Slow.class)).hasToString("@Lento");
        assertThat(MetaQueries.has(ComposedSlow.class)).hasToString("@Lento");
        assertThat(MetaQueries.has(Priority.class, priority -> true)).hasToString("@Priority(predicate)");
    }
}
