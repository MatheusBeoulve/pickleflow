package io.pickleflow.gherkin.model;

import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GherkinModelTest {

    @Test
    void buildsExtendedGherkinHierarchyEffectiveTagsAndSchemas() {
        Tag featureTag = Tag.of("smoke");
        Tag ruleTag = Tag.builder("owner").attribute("team", "checkout").build();
        Tag scenarioTag = Tag.of("critical", Map.of("retries", 2, "labels", List.of("fast", "e2e")));

        DataTable table = DataTable.builder().addRow("sku", "qty").addRow("BOOK-1", "2").build();
        DocString payload = DocString.of("json", "{\"currency\":\"USD\"}");
        StepNode step = StepNode.given("a cart with items").toBuilder()
                .dataTable(table)
                .docString(payload)
                .line(12)
                .column(5)
                .build();

        Scenario scenario = Scenario.builder()
                .name("Apply discount")
                .tags(List.of(scenarioTag))
                .steps(List.of(step))
                .line(10)
                .column(3)
                .build();
        Rule rule = Rule.builder()
                .name("Promotions")
                .tags(List.of(ruleTag))
                .scenarios(List.of(scenario))
                .build();
        Feature feature = Feature.builder()
                .name("Checkout")
                .sourceUri(URI.create("classpath:features/checkout.feature"))
                .tags(List.of(featureTag))
                .rules(List.of(rule))
                .build();

        assertThat(feature.name()).isEqualTo("Checkout");
        assertThat(step.location()).isEqualTo(new Location(12, 5));
        assertThat(step.hasDataTable()).isTrue();
        assertThat(step.hasDocString()).isTrue();
        assertThat(EffectiveTags.of(feature, rule, scenario))
                .containsExactly(featureTag, ruleTag, scenarioTag);

        TagType criticalType = new TagType(
                "com.acme.Critical",
                "critical",
                List.of(),
                "Marks high-priority scenarios",
                List.of(MetaTarget.SCENARIO),
                false,
                "",
                List.of(
                        TagAttribute.of("retries", AttributeType.of(AttributeType.Kind.INT), 1),
                        TagAttribute.of("labels", AttributeType.of(AttributeType.Kind.STRING).arrayOf(), List.of())));
        assertThat(TagValues.unknownAttributes(criticalType, scenarioTag)).isEmpty();
        assertThat(TagValues.values(criticalType, scenarioTag))
                .containsEntry("retries", 2)
                .containsEntry("labels", List.of("fast", "e2e"));

        StepType stepType = new StepType(
                "CheckoutSteps#seed",
                StepType.Kind.GIVEN,
                "a cart with items",
                StepType.PatternKind.EXPRESSION,
                List.of(),
                StepType.Argument.DATA_TABLE,
                "Seeds a cart",
                "");
        ParameterTypeSchema paramType = new ParameterTypeSchema("{sku}", List.of("[A-Z]+-\\d+"), 0, "", "String", "");

        GherkinVocabulary vocabulary = GherkinVocabulary.standard().toBuilder()
                .dialects(GherkinDialects.builtIn())
                .tagType(criticalType)
                .stepType(stepType)
                .parameterType(paramType)
                .docStringTypes(List.of("json"))
                .build();

        Vocabularies.Reading reading = Vocabularies.read(Vocabularies.write(vocabulary));
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().tagType("critical")).contains(criticalType);
        assertThat(reading.vocabulary().tagType("com.acme.Critical")).contains(criticalType);
        assertThat(reading.vocabulary().tagType("@com.acme.Critical")).contains(criticalType);
        assertThat(reading.vocabulary().stepType("CheckoutSteps#seed")).contains(stepType);
        assertThat(reading.vocabulary().parameterType("{sku}")).contains(paramType);
        assertThat(ValueSyntax.DEFAULT.find("url=${api.url:http://localhost} id=#{#id}")).hasSize(2);

        Map<String, Object> legacyFormat = Map.of(
                "format", Vocabularies.FORMAT,
                "tagTypes", List.of(Map.of("name", "smoke")));
        Vocabularies.Reading legacyReading = Vocabularies.read(legacyFormat);
        assertThat(legacyReading.problems()).isEmpty();
        assertThat(legacyReading.vocabulary().tagType("smoke"))
                .get()
                .extracting(TagType::id, TagType::name)
                .containsExactly("smoke", "smoke");
    }
}
