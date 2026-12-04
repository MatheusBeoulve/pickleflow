package io.pickleflow.gherkin.model.vocabulary;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the vocabulary format: hosts store and send vocabularies, so what a vocabulary looks like as data is a contract.
 * A change that makes a test here fail changes the format: bump {@link Vocabularies#FORMAT} and keep reading the older
 * one.
 */
class VocabularyFormatTest {

    private static final String BUMP = "a change to the vocabulary format: bump Vocabularies.FORMAT, keep reading %d";

    private static final TagType WHO = new TagType("acme.Who", "Who", List.of(), "", List.of(MetaTarget.values()), false,
            "", List.of(TagAttribute.of("id", AttributeType.of(AttributeType.Kind.STRING), null)));

    private static final GherkinVocabulary EVERYTHING = GherkinVocabulary.builder()
            .tagType(new TagType("acme.Audit", "Audit", List.of("Auditar"), "Audits", List.of(MetaTarget.SCENARIO), true,
                    "old", List.of(
                    TagAttribute.of("by", AttributeType.tagOf("Who", WHO).arrayOf(), List.of()),
                    new TagAttribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), "READ",
                            List.of()))))
            .stepType(new StepType("Pay#pay", StepType.Kind.WHEN, "I pay {int}", StepType.PatternKind.EXPRESSION,
                    List.of(StepType.Parameter.of("amount", "int")), StepType.Argument.DATA_TABLE, "Pays", ""))
            .replaceParameterTypes(List.of(new ParameterTypeSchema("$cents", List.of("(\\d+)c"), 1, "", "long", "Cents")))
            .docStringTypes(List.of("json"))
            .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").placeholderDefault("|").noExpressions().build())
            .variable("url", "The URL")
            .origin(new GherkinVocabulary.Origin("test", "2026-12-04T00:00:00Z", "abc"))
            .build();

    @Test
    void theFormatIsVersionOne() {
        assertThat(Vocabularies.FORMAT).as(BUMP, 1).isEqualTo(1);
        assertThat(Vocabularies.write(EVERYTHING)).containsEntry("format", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachKindOfObjectHasTheseFields() {
        Map<String, Object> data = Vocabularies.write(EVERYTHING);

        assertThat(data.keySet()).as(BUMP, 1).containsExactly("format", "origin", "dialects", "tagTypes", "stepTypes",
                "parameterTypes", "docStringTypes", "valueSyntax", "variables");
        assertThat(object(data.get("origin")).keySet()).as(BUMP, 1)
                .containsExactly("producer", "exportedAt", "fingerprint");
        Map<String, Object> dialect = first(data.get("dialects"));
        assertThat(dialect.keySet()).as(BUMP, 1).containsExactly("code", "name", "nativeName", "aliases", "keywords");
        assertThat(object(dialect.get("keywords")).keySet()).as(BUMP, 1).containsExactly("feature", "rule",
                "background", "scenario", "scenarioOutline", "examples", "given", "when", "then", "and", "but");
        Map<String, Object> tagType = first(data.get("tagTypes"));
        assertThat(tagType.keySet()).as(BUMP, 1).containsExactly("id", "name", "aliases", "description", "targets",
                "repeatable", "deprecatedReason", "attributes");
        List<Object> attributes = (List<Object>) tagType.get("attributes");
        Map<String, Object> by = object(attributes.get(0));
        assertThat(by.keySet()).as(BUMP, 1).containsExactly("name", "type", "default", "aliases");
        assertThat(object(by.get("type")).keySet()).as(BUMP, 1)
                .containsExactly("kind", "array", "name", "constants", "tag");
        assertThat(object(object(attributes.get(1)).get("type")).keySet()).as(BUMP, 1)
                .containsExactly("kind", "array", "name", "constants");
        Map<String, Object> stepType = first(data.get("stepTypes"));
        assertThat(stepType.keySet()).as(BUMP, 1).containsExactly("id", "kind", "pattern", "patternKind",
                "parameters", "argument", "description", "deprecatedReason");
        assertThat(first(stepType.get("parameters")).keySet()).as(BUMP, 1).containsExactly("name", "type");
        assertThat(first(data.get("parameterTypes")).keySet()).as(BUMP, 1)
                .containsExactly("placeholder", "regexps", "valueGroup", "escape", "type", "description");
        Map<String, Object> valueSyntax = object(data.get("valueSyntax"));
        assertThat(valueSyntax.keySet()).as(BUMP, 1).containsExactly("placeholder", "placeholderDefault", "expression");
        assertThat(object(valueSyntax.get("placeholder")).keySet()).as(BUMP, 1).containsExactly("open", "close");
        assertThat(first(data.get("variables")).keySet()).as(BUMP, 1).containsExactly("name", "description");
    }

    @Test
    void theValuesAreWrittenThisWay() {
        Map<String, Object> data = Vocabularies.write(EVERYTHING);

        assertThat(first(data.get("parameterTypes"))).as(BUMP, 1).isEqualTo(Map.of("placeholder", "$cents",
                "regexps", List.of("(\\d+)c"), "valueGroup", 1, "escape", "", "type", "long", "description", "Cents"));
        assertThat(first(data.get("stepTypes"))).as(BUMP, 1).containsEntry("kind", "WHEN")
                .containsEntry("patternKind", "EXPRESSION").containsEntry("argument", "DATA_TABLE");
        assertThat(first(data.get("tagTypes"))).as(BUMP, 1).containsEntry("targets", List.of("SCENARIO"))
                .containsEntry("repeatable", true);
        assertThat(object(data.get("valueSyntax"))).as(BUMP, 1).containsEntry("expression", null)
                .containsEntry("placeholderDefault", "|");
    }

    @Test
    void itReadsWhatItWrites() {
        Vocabularies.Reading reading = Vocabularies.read(Vocabularies.write(EVERYTHING));

        assertThat(reading.problems()).isEmpty();
        assertThat(Vocabularies.write(reading.vocabulary())).isEqualTo(Vocabularies.write(EVERYTHING));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> first(Object list) {
        assertThat(list).isInstanceOf(List.class);
        return object(((List<Object>) list).get(0));
    }
}
