package io.github.pickleflow.gherkin.wasm;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelMapperTest {

    private static final Gherkin GHERKIN = DefaultGherkin.builder().build();

    @Test
    void writesAFeatureInTheShapeTheTypeScriptTypesDeclare() {
        Feature feature = GHERKIN.parse("""
                # a comment
                @smoke
                Feature: Checkout
                  Background:
                    Given a shop
                  Rule: Paying
                    Scenario: Card
                      When I pay
                        | amount |
                        | 10     |
                """, null).get(0);

        Map<String, Object> written = ModelMapper.feature(feature);

        assertThat(written).containsOnlyKeys("id", "language", "extended", "name", "description", "line", "column",
                "tags", "background", "scenarios", "rules", "comments");
        assertThat(written).containsEntry("name", "Checkout").containsEntry("language", "en")
                .containsEntry("extended", false).containsEntry("line", 3);
        assertThat(written.get("tags")).isEqualTo(List.of(Map.of("name", "@smoke", "attributes", Map.of(),
                "line", 2, "column", 1)));
        assertThat(written.get("comments")).isEqualTo(List.of(Map.of("text", " a comment", "line", 1)));
        assertThat(written.get("scenarios")).isEqualTo(List.of());

        Map<?, ?> background = (Map<?, ?>) written.get("background");
        assertThat(((List<?>) background.get("steps"))).hasSize(1);

        Map<?, ?> rule = (Map<?, ?>) ((List<?>) written.get("rules")).get(0);
        assertThat(rule.get("name")).isEqualTo("Paying");
        assertThat(rule.get("background")).isNull();
        Map<?, ?> scenario = (Map<?, ?>) ((List<?>) rule.get("scenarios")).get(0);
        assertThat(scenario.get("outline")).isEqualTo(false);
        assertThat(scenario.get("exampleRow")).isNull();
        Map<?, ?> step = (Map<?, ?>) ((List<?>) scenario.get("steps")).get(0);
        assertThat(step.get("keyword")).isEqualTo("WHEN");
        assertThat(step.get("text")).isEqualTo("I pay");
        assertThat(step.get("dataTable")).isEqualTo(List.of(List.of("amount"), List.of("10")));
        assertThat(step.get("docString")).isNull();
    }

    @Test
    void anExpandedScenarioSaysWhichExampleRowItCameFrom() {
        Feature feature = GHERKIN.expand(GHERKIN.parse("""
                Feature: F
                  Scenario Outline: Pay with <method>
                    Given I pay with <method>
                    Examples: Cards
                      | method |
                      | visa   |
                """, null).get(0));

        Map<?, ?> scenario = (Map<?, ?>) ModelMapper.scenarios(feature.scenarios()).get(0);

        Map<?, ?> row = (Map<?, ?>) scenario.get("exampleRow");
        assertThat(row.get("examplesName")).isEqualTo("Cards");
        assertThat(row.get("values")).isEqualTo(Map.of("method", "visa"));
        assertThat(row.get("line")).isEqualTo(6);
    }

    @Test
    void readsAStepFromAKeywordAndText() {
        StepNode step = ModelMapper.parseStep("When", "I pay");

        assertThat(step.keyword()).isEqualTo(StepKeyword.WHEN);
        assertThat(step.rawKeyword()).isEqualTo("When");
        assertThat(step.text()).isEqualTo("I pay");
    }

    @Test
    void readsAStepObjectWithItsTableAndDocString() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("contentType", "json");
        doc.put("content", "{}");
        doc.put("delimiter", "```");
        StepNode step = ModelMapper.parseStep(Map.of(
                "keyword", "Then",
                "text", "I own it",
                "dataTable", List.of(List.of("a"), List.of("1")),
                "docString", doc), null);

        assertThat(step.keyword()).isEqualTo(StepKeyword.THEN);
        assertThat(step.rawKeyword()).isEqualTo("Then");
        assertThat(step.dataTable().rows()).containsExactly(List.of("a"), List.of("1"));
        assertThat(step.docString()).isEqualTo(new DocString("json", "{}", "```"));
    }

    @Test
    void aStepKeywordNoneKnowsIsGivenAndKeepsItsText() {
        assertThat(ModelMapper.parseStep("Soit", "a cart").keyword()).isEqualTo(StepKeyword.GIVEN);
        StepNode fromObject = ModelMapper.parseStep(Map.of("text", "x", "rawKeyword", "But"), null);
        assertThat(fromObject.keyword()).isEqualTo(StepKeyword.BUT);
        assertThat(ModelMapper.parseStep(Map.of("text", "x"), null).keyword()).isEqualTo(StepKeyword.GIVEN);
    }

    @Test
    void aStepThatIsNotOneSaysWhy() {
        assertThatThrownBy(() -> ModelMapper.parseStep("Given", null))
                .hasMessage("Missing required step text argument");
        assertThatThrownBy(() -> ModelMapper.parseStep(null, "x"))
                .hasMessage("Expected step object or keyword string");
        assertThatThrownBy(() -> ModelMapper.parseStep(3, "x"))
                .hasMessage("Expected step object or keyword string");
        assertThatThrownBy(() -> ModelMapper.parseStep(Map.of("keyword", "Given"), null))
                .hasMessage("Missing required string property 'text'");
    }

    @Test
    void readsATagObjectWithAttributes() {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("maxAttempts", 3);
        attributes.put("reason", "flaky");

        Tag tag = ModelMapper.parseTagObject(Map.of("name", "Retry", "attributes", attributes));

        assertThat(tag.name()).isEqualTo("@Retry");
        assertThat(tag.attributes()).containsExactly(Map.entry("maxAttempts", 3), Map.entry("reason", "flaky"));
        assertThat(ModelMapper.parseTagObject(Map.of("name", "smoke")).attributes()).isEmpty();
    }

    @Test
    void aTagThatIsNotOneSaysWhy() {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("reason", null);

        assertThatThrownBy(() -> ModelMapper.parseTagObject("@smoke"))
                .hasMessage("Expected string or tag object { name, attributes }");
        assertThatThrownBy(() -> ModelMapper.parseTagObject(Map.of("attributes", Map.of())))
                .hasMessage("Missing required string property 'name'");
        assertThatThrownBy(() -> ModelMapper.parseTagObject(Map.of("name", "Retry", "attributes", attributes)))
                .hasMessage("Tag attribute 'reason' cannot be null");
    }

    @Test
    void formatOptionsKeepTheLineSeparatorUnlessToldOtherwise() {
        String crlf = "Feature: F\r\n";

        assertThat(ModelMapper.parseFormatOptions(null, crlf).lineSeparator()).isEqualTo("\r\n");
        assertThat(ModelMapper.parseFormatOptions(Map.of(), crlf).lineSeparator()).isEqualTo("\r\n");
        assertThat(ModelMapper.parseFormatOptions(Map.of("preserveLineSeparator", false), crlf))
                .isEqualTo(GherkinFormatter.Options.DEFAULT);
        assertThat(ModelMapper.parseFormatOptions(
                Map.of("indent", "    ", "tagWrapColumn", 40, "lineSeparator", "\n"), crlf))
                .isEqualTo(new GherkinFormatter.Options("    ", 40, "\n"));
        assertThatThrownBy(() -> ModelMapper.parseFormatOptions("tabs", crlf))
                .hasMessage("Expected formatting options object");
        assertThatThrownBy(() -> ModelMapper.parseFormatOptions(Map.of("tagWrapColumn", 4.5), crlf))
                .hasMessage("Expected integer for 'tagWrapColumn'");
    }

    @Test
    void appliesTextEdits() {
        List<Object> edits = List.of(
                Map.of("offset", 0, "end", 7, "replacement", "Feature"),
                Map.of("offset", 9, "end", 10, "replacement", "Shop"));

        assertThat(ModelMapper.applyTextEdits("Funcion: F\n", edits)).isEqualTo("Feature: Shop\n");
        assertThatThrownBy(() -> ModelMapper.applyTextEdits("x", Map.of()))
                .hasMessage("Expected array of text edits");
        assertThatThrownBy(() -> ModelMapper.applyTextEdits("x", List.of("edit")))
                .hasMessage("Expected edit object at index 0");
        assertThatThrownBy(() -> ModelMapper.applyTextEdits("x", List.of(Map.of("offset", 0, "end", 1))))
                .hasMessage("Missing required string property 'replacement'");
    }

    @Test
    void aSelectorIsAnIndexOrAName() {
        List<String> names = List.of("Pay", "Refund");

        assertThat(ModelMapper.resolveIndex(names, 1, "scenario")).isEqualTo(1);
        assertThat(ModelMapper.resolveIndex(names, 1.0, "scenario")).isEqualTo(1);
        assertThat(ModelMapper.resolveIndex(names, "Refund", "scenario")).isEqualTo(1);
    }

    @Test
    void aSelectorThatSelectsNothingSaysWhy() {
        List<String> names = List.of("Pay");

        assertThatThrownBy(() -> ModelMapper.resolveIndex(names, null, "scenario"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing required selector 'scenario'");
        assertThatThrownBy(() -> ModelMapper.resolveIndex(names, 0.5, "scenario"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Expected integer index for 'scenario'");
        assertThatThrownBy(() -> ModelMapper.resolveIndex(names, 1, "scenario"))
                .isInstanceOf(GherkinException.class)
                .hasMessage("No scenario at index 1");
        assertThatThrownBy(() -> ModelMapper.resolveIndex(names, "Refund", "scenario"))
                .isInstanceOf(GherkinException.class)
                .hasMessage("No scenario named 'Refund'");
        assertThatThrownBy(() -> ModelMapper.resolveIndex(names, true, "scenario"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Expected number or string for 'scenario'");
    }
}
