package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.jvm.MetaQueries;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.query.SampleFeatures.Priority;
import io.pickleflow.gherkin.query.SampleFeatures.Retry;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;

import static io.pickleflow.gherkin.query.SampleFeatures.CARD_PAYMENT;
import static io.pickleflow.gherkin.query.SampleFeatures.CHECKOUT;
import static io.pickleflow.gherkin.query.SampleFeatures.DISCOUNT_TIERS;
import static io.pickleflow.gherkin.query.SampleFeatures.VOLUME_PRICING;
import static org.assertj.core.api.Assertions.assertThat;

class ModelQueryTargetTest {

    @Test
    void enumeratesScenariosWithTheirRules() {
        assertThat(ModelQueryTarget.scenariosOf(CHECKOUT)).satisfiesExactly(
                top -> {
                    assertThat(top.scenario()).contains(CARD_PAYMENT);
                    assertThat(top.rule()).isEmpty();
                },
                inRule -> {
                    assertThat(inRule.scenario()).contains(VOLUME_PRICING);
                    assertThat(inRule.rule()).contains(DISCOUNT_TIERS);
                });
        assertThat(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING).rule()).contains(DISCOUNT_TIERS);
        assertThat(ModelQueryTarget.of(CHECKOUT, CARD_PAYMENT).rule()).isEmpty();
        assertThat(ModelQueryTarget.of(CHECKOUT).scenario()).isEmpty();
    }

    @Test
    void collectsEffectiveTagsOutermostFirst() {
        assertThat(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING).tags()).extracting(Tag::name)
                .containsExactly("@commerce", "@Priority", "@Environments", "@slow", "@Priority", "@bulk");
        assertThat(ModelQueryTarget.of(CHECKOUT).tags()).extracting(Tag::name)
                .containsExactly("@commerce", "@Priority");
    }

    @Test
    void bindsMetaTagsFromTheNearestLevel() {
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, CARD_PAYMENT), Priority.class)).map(Priority::value).contains(2);
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING), Priority.class)).map(Priority::value).contains(1);
        assertThat(TagBinder.find(ModelQueryTarget.of(CHECKOUT, CARD_PAYMENT), Retry.class))
                .hasValueSatisfying(retry -> {
                    assertThat(retry.maxAttempts()).isEqualTo(3);
                    assertThat(retry.reason()).isEqualTo("gateway");
                });
        assertThat(MetaQueries.has(Priority.class, p -> p.value() >= 2).matches(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING)))
                .isFalse();
        assertThat(MetaQueries.has(Retry.class).matches(ModelQueryTarget.of(CHECKOUT, VOLUME_PRICING))).isFalse();
    }

    @Meta("CustomSlow")
    @Retention(RetentionPolicy.RUNTIME)
    @interface SlowTag {}

    @Retention(RetentionPolicy.RUNTIME)
    @interface PlainTag {}

    @Test
    void treatsUnbindableTagsAsAbsent() {
        Scenario scenario = Scenario.builder().name("Broken").addTag(Tag.of("Priority", Map.of("value", "high"))).build();
        Feature feature = Feature.builder().name("F").addScenario(scenario).build();

        assertThat(TagBinder.find(ModelQueryTarget.of(feature, scenario), Priority.class)).isEmpty();

        Feature inherited = Feature.builder().name("F").addTag(Tag.of("Priority", 2)).addScenario(scenario).build();
        assertThat(TagBinder.find(ModelQueryTarget.of(inherited, scenario), Priority.class)).map(Priority::value).contains(2);
    }

    @Test
    void enforcesMetaAndCustomTagName() {
        Scenario s = Scenario.builder()
                .name("S")
                .addTag(Tag.of("SlowTag"))
                .addTag(Tag.of("PlainTag"))
                .build();
        Feature f = Feature.builder().name("F").addScenario(s).build();

        assertThat(TagBinder.find(ModelQueryTarget.of(f, s), SlowTag.class)).isEmpty();
        assertThat(TagBinder.find(ModelQueryTarget.of(f, s), PlainTag.class)).isEmpty();

        Scenario custom = Scenario.builder().name("S").addTag(Tag.of("CustomSlow")).build();
        Feature f2 = Feature.builder().name("F2").addScenario(custom).build();
        assertThat(TagBinder.find(ModelQueryTarget.of(f2, custom), SlowTag.class)).isPresent();
    }

    @Test
    void resolvesTheRuleOfAScenarioInstance() {
        Scenario shared = Scenario.builder().name("Same").build();
        Rule first = Rule.builder().name("First").addScenario(shared).build();
        Rule second = Rule.builder().name("Second").addScenario(Scenario.builder().name("Same").build()).build();
        Feature feature = Feature.builder().name("F").addRule(first).addRule(second).build();

        assertThat(ModelQueryTarget.of(feature, second.scenarios().getFirst()).rule()).contains(second);
        assertThat(ModelQueryTarget.of(feature, shared).rule()).contains(first);
    }
}
