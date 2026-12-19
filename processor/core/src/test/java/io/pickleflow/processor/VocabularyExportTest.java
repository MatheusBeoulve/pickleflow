package io.pickleflow.processor;

import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VocabularyExportTest {

    @TempDir
    Path directory;

    @Test
    void processorEmitsVocabularyJsonThatRoundTripsThroughVocabularies() throws Exception {
        Compilation compilation = new Compilation(directory)
                .source("shop.Retry", """
                        package shop;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Meta(targets = MetaTarget.SCENARIO, description = "Retries failing scenarios")
                        public @interface Retry {
                            int max() default 2;
                        }
                        """)
                .source("shop.CartSteps", """
                        package shop;

                        import io.pickleflow.gherkin.model.DataTable;
                        import io.pickleflow.glue.annotation.api.*;
                        import java.util.List;

                        public class CartSteps {
                            public record ItemRow(String sku, int qty) {}

                            @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                            public String parseSku(String raw) {
                                return raw;
                            }

                            @DocStringType("json")
                            public String jsonPayload(String body) {
                                return body;
                            }

                            @DataTableType
                            public List<ItemRow> itemRows(DataTable table) {
                                return List.of();
                            }

                            @When("the customer adds {sku}")
                            @Where("@Retry")
                            public void addSku(String sku, List<ItemRow> rows) {}
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        Path vocabFile = compilation.classes().resolve("META-INF/pickleflow/vocabulary.json");
        assertThat(vocabFile).exists();

        assertThat(PublishedSchemas.errors(Vocabularies.class, "vocabulary.schema.json", vocabFile)).isEmpty();
        String json = Files.readString(vocabFile, StandardCharsets.UTF_8);
        Object plain;
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            plain = toPlain(reader.readValue());
        }
        Vocabularies.Reading reading = Vocabularies.read(plain);
        assertThat(reading.problems()).isEmpty();

        GherkinVocabulary vocabulary = reading.vocabulary();
        assertThat(vocabulary.origin()).isNotNull();
        assertThat(vocabulary.origin().producer()).isEqualTo("pickleflow-processor");
        assertThat(vocabulary.origin().fingerprint()).startsWith("sha256:");
        assertThat(vocabulary.tagTypes()).extracting(tag -> tag.name()).contains("Retry");
        assertThat(vocabulary.stepTypes()).extracting(StepType::pattern)
                .contains("the customer adds {sku}");
        assertThat(vocabulary.stepTypes().get(0).where()).isEqualTo("(@Retry)");
        assertThat(vocabulary.stepTypes().get(0).argument()).isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(vocabulary.stepTypes().get(0).parameters())
                .extracting(StepType.Parameter::name)
                .containsExactly("sku", "rows");
        assertThat(vocabulary.parameterTypes()).extracting(param -> param.placeholder()).contains("{sku}");
        assertThat(vocabulary.docStringTypes()).contains("json");

        // each own step and tag type names where it is declared, relative to the vocabulary file
        Path source = directory.resolve("src/shop/CartSteps.java");
        SourceLocation step = vocabulary.stepTypes().get(0).source();
        assertThat(step).isNotNull();
        assertThat(step.uri()).as(vocabFile + " " + step.uri()).startsWith("../").doesNotContain(directory.toString());
        assertThat(Path.of(vocabFile.getParent().toUri().resolve(step.uri()))).isEqualTo(source);
        assertThat(step.symbol()).isEqualTo("shop.CartSteps#addSku");
        assertThat(Files.readAllLines(source).get(step.at().line() - 1).substring(step.at().column() - 1))
                .startsWith("@When(\"the customer adds {sku}\")");
        SourceLocation tag = vocabulary.tagTypes().stream().filter(type -> type.name().equals("Retry"))
                .findFirst().orElseThrow().source();
        assertThat(tag).isNotNull();
        assertThat(tag.symbol()).isEqualTo("shop.Retry");
        assertThat(Path.of(vocabFile.getParent().toUri().resolve(tag.uri())))
                .isEqualTo(directory.resolve("src/shop/Retry.java"));

        // parameter types and converters too, converters with the step definitions they serve
        SourceLocation sku = vocabulary.parameterTypes().stream().filter(type -> type.placeholder().equals("{sku}"))
                .findFirst().orElseThrow().source();
        assertThat(sku).isNotNull();
        assertThat(sku.symbol()).isEqualTo("shop.CartSteps#parseSku");
        assertThat(vocabulary.parameterTypes().stream().filter(type -> type.placeholder().equals("{int}"))
                .findFirst().orElseThrow().source()).as("a default is declared nowhere").isNull();
        String addSku = vocabulary.stepTypes().get(0).id();
        assertThat(vocabulary.converters()).satisfiesExactlyInAnyOrder(
                converter -> {
                    assertThat(converter.kind()).isEqualTo(GherkinVocabulary.Converter.Kind.DOC_STRING);
                    assertThat(converter.contentType()).isEqualTo("json");
                    assertThat(converter.steps()).isEmpty();
                    assertThat(converter.source()).isNotNull();
                    assertThat(converter.source().symbol()).isEqualTo("shop.CartSteps#jsonPayload");
                },
                converter -> {
                    assertThat(converter.kind()).isEqualTo(GherkinVocabulary.Converter.Kind.DATA_TABLE);
                    assertThat(converter.type()).isEqualTo("List");
                    assertThat(converter.steps()).containsExactly(addSku);
                    assertThat(converter.source()).isNotNull();
                    assertThat(converter.source().symbol()).isEqualTo("shop.CartSteps#itemRows");
                });
    }

    private static @Nullable Object toPlain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, toPlain(item)));
                yield map;
            }
            case ARRAY -> {
                List<@Nullable Object> list = new ArrayList<>();
                for (JsonValue item : (JsonArray) value) {
                    list.add(toPlain(item));
                }
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> {
                JsonNumber number = (JsonNumber) value;
                yield number.isIntegral() ? (Object) number.longValueExact() : number.bigDecimalValue();
            }
            case TRUE -> true;
            case FALSE -> false;
            case NULL -> null;
        };
    }
}
