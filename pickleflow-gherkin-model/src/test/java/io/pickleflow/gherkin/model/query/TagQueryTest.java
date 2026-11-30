package io.pickleflow.gherkin.model.query;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.pickleflow.gherkin.model.query.SampleFeatures.CHECKOUT;
import static io.pickleflow.gherkin.model.query.SampleFeatures.FEATURES;
import static org.assertj.core.api.Assertions.assertThat;

class TagQueryTest {

    @Test
    void collectsTagsInDocumentOrder() {
        assertThat(TagQuery.from(CHECKOUT).findTagNames())
                .containsExactly("commerce", "Priority", "smoke", "Retry", "Environments", "slow", "bulk");
        assertThat(TagQuery.from(FEATURES).named("Priority").annotationsOnly().findValuesAsString())
                .containsExactly("2", "1");
        assertThat(TagQuery.from(FEATURES).named("smoke").count()).isEqualTo(2);
        assertThat(TagQuery.from(FEATURES).markersOnly().named("Priority").count()).isZero();
    }

    @Test
    void filtersByValuesAndAttributes() {
        assertThat(TagQuery.from(FEATURES).withValue(1).find()).extracting(Tag::name).containsExactly("@Priority");
        assertThat(TagQuery.from(FEATURES).withAttribute("reason", "GATEWAY").find())
                .extracting(Tag::name).containsExactly("@Retry");
        assertThat(TagQuery.from(FEATURES).withValue("prod").find()).extracting(Tag::name)
                .containsExactly("@Environments");
    }

    @Test
    void matchesTagsHoldingNestedObjectMaps() {
        Tag owners = Tag.of("Owners", Map.of("value", List.of(Map.of("name", "Roberto", "access", "FULL"))));
        Feature feature = Feature.builder().name("F")
                .addScenario(Scenario.builder().name("S").addTag(owners).build()).build();

        assertThat(TagQuery.from(feature).named("Owners")
                .matching(tag -> tag.value().filter(List.class::isInstance).isPresent()).find())
                .containsExactly(owners);
        assertThat(ScenarioQuery.from(feature).whereTag("Owners")
                .matching(tag -> tag.value().stream().filter(List.class::isInstance).flatMap(value -> ((List<?>) value).stream())
                        .anyMatch(entry -> entry instanceof Map<?, ?> map && "Roberto".equals(map.get("name"))))
                .count()).isEqualTo(1);
    }
}
