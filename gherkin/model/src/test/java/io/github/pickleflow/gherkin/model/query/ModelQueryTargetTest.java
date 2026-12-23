package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import static io.github.pickleflow.gherkin.model.query.SampleFeatures.CARD_PAYMENT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.CHECKOUT;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.DISCOUNT_TIERS;
import static io.github.pickleflow.gherkin.model.query.SampleFeatures.VOLUME_PRICING;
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
    void resolvesTheRuleOfAScenarioInstance() {
        Scenario shared = Scenario.builder().name("Same").build();
        Rule first = Rule.builder().name("First").addScenario(shared).build();
        Rule second = Rule.builder().name("Second").addScenario(Scenario.builder().name("Same").build()).build();
        Feature feature = Feature.builder().name("F").addRule(first).addRule(second).build();

        assertThat(ModelQueryTarget.of(feature, second.scenarios().getFirst()).rule()).contains(second);
        assertThat(ModelQueryTarget.of(feature, shared).rule()).contains(first);
    }
}
