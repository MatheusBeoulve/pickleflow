package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link TagBinder} and {@link MetaQueries} over targets of the model ({@link ModelQueryTarget}). */
class TagBindingOverModelTest {

    @Meta("Priority")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Priority {
        int value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts() default 1;

        String reason() default "";
    }

    @Meta("CustomSlow")
    @Retention(RetentionPolicy.RUNTIME)
    @interface SlowTag {}

    @Retention(RetentionPolicy.RUNTIME)
    @interface PlainTag {}

    private static final Scenario CARD_PAYMENT = Scenario.builder()
            .name("Complete card payment")
            .addTag(Tag.of("Retry", Map.of("maxAttempts", 3, "reason", "gateway")))
            .build();

    private static final Scenario VOLUME_PRICING = Scenario.builder()
            .name("Volume pricing")
            .addTag(Tag.of("Priority", 1))
            .build();

    private static final Feature CHECKOUT = Feature.builder()
            .name("Checkout Processing")
            .addTag(Tag.of("Priority", 2))
            .addScenario(CARD_PAYMENT)
            .addRule(Rule.builder().name("Discount Tiers").addScenario(VOLUME_PRICING).build())
            .build();

    @Test
    void bindsMetaTagsFromTheNearestLevel() {
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, CARD_PAYMENT), Priority.class))
                .map(Priority::value).contains(2);
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING), Priority.class))
                .map(Priority::value).contains(1);
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, CARD_PAYMENT), Retry.class))
                .hasValueSatisfying(retry -> {
                    assertThat(retry.maxAttempts()).isEqualTo(3);
                    assertThat(retry.reason()).isEqualTo("gateway");
                });
        assertThat(MetaQueries.has(Priority.class, p -> p.value() >= 2)
                .matches(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING))).isFalse();
        assertThat(MetaQueries.has(Retry.class).matches(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING))).isFalse();
    }

    @Test
    void treatsUnbindableTagsAsAbsent() {
        Scenario scenario = Scenario.builder().name("Broken").addTag(Tag.of("Priority", Map.of("value", "high"))).build();
        Feature feature = Feature.builder().name("F").addScenario(scenario).build();

        assertThat(TagBinder.find(ModelQueryTarget.of(feature, scenario), Priority.class)).isEmpty();

        Feature inherited = Feature.builder().name("F").addTag(Tag.of("Priority", 2)).addScenario(scenario).build();
        assertThat(TagBinder.find(ModelQueryTarget.of(inherited, scenario), Priority.class))
                .map(Priority::value).contains(2);
    }

    @Test
    void enforcesMetaAndCustomTagName() {
        Scenario s = Scenario.builder().name("S").addTag(Tag.of("SlowTag")).addTag(Tag.of("PlainTag")).build();
        Feature f = Feature.builder().name("F").addScenario(s).build();

        assertThat(TagBinder.find(ModelQueryTarget.of(f, s), SlowTag.class)).isEmpty();
        assertThat(TagBinder.find(ModelQueryTarget.of(f, s), PlainTag.class)).isEmpty();

        Scenario custom = Scenario.builder().name("S").addTag(Tag.of("CustomSlow")).build();
        Feature f2 = Feature.builder().name("F2").addScenario(custom).build();
        assertThat(TagBinder.find(ModelQueryTarget.of(f2, custom), SlowTag.class)).isPresent();
    }
}
