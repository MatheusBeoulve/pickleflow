package io.github.pickleflow.gherkin.model.vocabulary;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The published {@code vocabulary.schema.json} is the contract of every producer, in any language: what
 * {@link Vocabularies} writes must conform to it, and what it rejects is what the reader cannot use.
 */
class VocabularySchemaTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Schema SCHEMA = schema();

    private static Schema schema() {
        try (InputStream in = Objects.requireNonNull(
                Vocabularies.class.getResourceAsStream("vocabulary.schema.json"), "vocabulary.schema.json")) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Error> errors(Object data) {
        JsonNode node = JSON.valueToTree(data);
        return SCHEMA.validate(node);
    }

    private static GherkinVocabulary everything() {
        TagType owner = new TagType("shop.Owner", "Owner", List.of(), "", List.of(), false, "",
                List.of(TagAttribute.of("name", AttributeType.of(AttributeType.Kind.STRING), null)));
        TagType retry = new TagType("shop.Retry", "Retry", List.of("Reintentar"), "Runs again", List.of(
                MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "", List.of(
                TagAttribute.of("max", AttributeType.of(AttributeType.Kind.INT), 2),
                TagAttribute.of("mark", AttributeType.of(AttributeType.Kind.CHAR), '*'),
                TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("FAST", "FULL")), "FAST"),
                TagAttribute.of("owners", AttributeType.tagOf("Owner", owner).arrayOf(), null)),
                List.of(MetaTarget.SCENARIO))
                .withSource(new SourceLocation("src/test/java/shop/Retry.java", new Location(12, 1), "Retry"));
        StepType pay = StepType.of("shop.PaySteps#pay", StepType.Kind.WHEN, "the shopper pays {int}",
                        List.of(StepType.Parameter.of("amount", "int")), StepType.Argument.DATA_TABLE, "Pays")
                .withWhere("@web")
                .withTable(new StepType.TableHeader(List.of("sku", "qty"), false))
                .withSource(new SourceLocation("src/test/java/shop/PaySteps.java", new Location(42, 5),
                        "PaySteps.pay"))
                .withFeatureDirectories(List.of("shop", ""));
        return GherkinVocabulary.builder()
                .origin(new GherkinVocabulary.Origin("hand", "2026-12-18T00:00:00Z", "abc",
                        List.of("../../../../src/test/resources/", "../../features/")))
                .tagTypes(List.of(retry))
                .stepTypes(List.of(pay, StepType.regex("shop.Steps#any", StepType.Kind.ANY, "^any (\\d+)$")
                        .withSource(SourceLocation.of("steps.py"))))
                .replaceParameterTypes(ParameterTypeSchema.defaults())
                .parameterType(new ParameterTypeSchema("{int}", List.of("\\d+"), 0, "", "Cents", "")
                        .withFeatureDirectories(List.of("shop")))
                .docStringTypes(List.of("json"))
                .build();
    }

    @Test
    void everythingWrittenConformsToTheSchema() {
        assertThat(errors(Vocabularies.write(everything()))).isEmpty();
        assertThat(errors(Vocabularies.write(GherkinVocabulary.standard()))).isEmpty();
    }

    @Test
    void whereADefinitionIsDeclaredIsReadBackAsWritten() {
        GherkinVocabulary vocabulary = everything();

        Vocabularies.Reading reading = Vocabularies.read(JSON.convertValue(Vocabularies.write(vocabulary), Map.class));

        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().stepTypes()).extracting(StepType::source).containsExactly(
                new SourceLocation("src/test/java/shop/PaySteps.java", new Location(42, 5), "PaySteps.pay"),
                SourceLocation.of("steps.py"));
        assertThat(reading.vocabulary().tagTypes()).singleElement().extracting(TagType::source)
                .isEqualTo(new SourceLocation("src/test/java/shop/Retry.java", new Location(12, 1), "Retry"));
        assertThat(reading.vocabulary().stepTypes()).isEqualTo(vocabulary.stepTypes());
        assertThat(reading.vocabulary().origin()).isEqualTo(vocabulary.origin());
        assertThat(reading.vocabulary().parameterTypes()).isEqualTo(vocabulary.parameterTypes());
    }

    @Test
    void aSourceThatCannotBeReadIsToldOfAndItsEntryStillRead() {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("id", "s");
        step.put("pattern", "a step");
        step.put("source", Map.of("uri", " ", "line", 0));
        Map<String, Object> data = Map.of("format", 1, "stepTypes", List.of(step));

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.vocabulary().stepTypes()).singleElement().satisfies(read -> {
            assertThat(read.id()).isEqualTo("s");
            assertThat(read.source()).isNull();
        });
        assertThat(reading.problems()).extracting(VocabularyProblem::path).containsExactly("stepTypes[0].source");
        assertThat(errors(data)).as("the schema refuses it too").isNotEmpty();
    }

    @Test
    void theSchemaRefusesWhatNoReaderCanUse() {
        assertThat(errors(Map.of("format", 2))).isNotEmpty();
        assertThat(errors(Map.of("format", 1, "stepTypes", List.of(Map.of("id", "s"))))).as("no pattern")
                .isNotEmpty();
        assertThat(errors(Map.of("format", 1, "stepTypes", List.of(Map.of("id", "s", "pattern", "p",
                "kind", "SOMETIMES"))))).isNotEmpty();
        assertThat(errors(Map.of("format", 1, "tagTypes", List.of(Map.of("name", "T",
                "attributes", List.of(Map.of("name", "m", "type", Map.of("kind", "ENUM")))))))).as("an enum's constants")
                .isNotEmpty();
        assertThat(errors(Map.of("format", 1, "stepTypes", List.of(Map.of("id", "s", "pattern", "p",
                "sourceFile", "x"))))).as("a misspelled field").isNotEmpty();
    }
}
