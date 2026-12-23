package io.github.pickleflow.gherkin.wasm;

import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs the WebAssembly API's work on the JVM: what each call returns, in the shapes {@code pickleflow-gherkin.d.ts}
 * declares, before {@code JsData} turns it into JavaScript.
 */
class PlainSessionTest {

    private static final TagType RETRY = new TagType("demo.Retry", "Retry", List.of("Retentar"),
            "Retries a scenario", List.of(MetaTarget.SCENARIO), false, "",
            List.of(TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 2)));
    private static final TagType SEVERITY = new TagType("demo.Severity", "Severity", List.of(), "Priority level",
            List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
            List.of(TagAttribute.of("level",
                    AttributeType.enumOf("SeverityLevel", List.of("LOW", "MEDIUM", "HIGH", "CRITICAL")), null)));
    private static final TagType LEGACY = new TagType("demo.Legacy", "Legacy", List.of(), "Legacy marker",
            List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "Use @Modern instead", List.of());

    private final PlainSession session = session(false, null);

    private static PlainSession session(boolean strictTags, @Nullable String severity) {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().tagTypes(List.of(RETRY, SEVERITY, LEGACY)).build();
        return new PlainSession(new Vocabularies.Reading(vocabulary, List.of()), strictTags, false, severity);
    }

    @Test
    void analyzesInOnePassWithSpansOnOneBasedLines() {
        String source = """
                # extended: true
                @Legacy
                Feature: Checkout
                  @Retry(maxAttempts = "bad")
                  Scenario Outline: Pay <method>
                    Given a cart with <unknown>
                    Examples:
                      | method |
                      | card   |
                """;

        Map<String, Object> analysis = session.analyze(source);

        assertThat(analysis).containsOnlyKeys("diagnostics", "highlights", "outline", "docStrings",
                "parameters");
        List<Map<String, Object>> diagnostics = maps(analysis.get("diagnostics"));
        assertThat(diagnostics).extracting(d -> d.get("code"))
                .contains("META_TAG_DEPRECATED", "META_TAG_ATTRIBUTE_INVALID", "OUTLINE_UNKNOWN_PARAMETER");
        Map<String, Object> invalid = diagnostics.stream()
                .filter(d -> d.get("code").equals("META_TAG_ATTRIBUTE_INVALID"))
                .findFirst()
                .orElseThrow();
        assertThat(invalid.get("group")).isEqualTo("META_TAG");
        assertThat(invalid.get("severity")).isEqualTo("ERROR");
        assertThat(invalid.get("line")).isEqualTo(4);
        assertThat((Integer) invalid.get("endLine")).isGreaterThanOrEqualTo(4);
        assertThat(invalid).containsKeys("offset", "end", "column", "endColumn", "message", "arguments", "related");
        assertThat(maps(analysis.get("parameters"))).extracting(p -> p.get("name"))
                .containsExactly("method", "unknown");
        assertPlain(analysis);
    }

    @Test
    void strictTagsReportUnknownTagsAtTheSeverityAsked() {
        String source = "Feature: F\n  @unknownFlag\n  Scenario: S\n    Given x\n";

        assertThat(maps(session.diagnostics(source))).noneMatch(d -> d.get("code").equals("META_TAG_UNKNOWN"));
        assertThat(maps(session(true, null).diagnostics(source)))
                .anyMatch(d -> d.get("code").equals("META_TAG_UNKNOWN") && d.get("severity").equals("ERROR"));
        assertThat(maps(session(true, "warning").diagnostics(source)))
                .anyMatch(d -> d.get("code").equals("META_TAG_UNKNOWN") && d.get("severity").equals("WARNING"));
    }

    @Test
    void completesAnAttributeWithItsTypeAndChoices() {
        String draft = "# extended: true\nFeature: F\n  @Severity(|)\n  Scenario: S\n";

        List<Map<String, Object>> items = maps(session.complete(draft.replace("|", ""), draft.indexOf('|')));

        Map<String, Object> level = items.stream()
                .filter(item -> item.get("kind").equals("ATTRIBUTE") && item.get("label").equals("level"))
                .findFirst()
                .orElseThrow();
        assertThat(level.get("insertText")).isEqualTo("level = LOW");
        assertThat(level.get("tail")).isEqualTo(": SeverityLevel");
        assertThat(level.get("tabStops")).isEqualTo(List.of(Map.of("offset", 8, "end", 11, "name", "level",
                "choices", List.of("LOW", "MEDIUM", "HIGH", "CRITICAL"))));
        assertPlain(items);
    }

    @Test
    void hoversATagAndFindsATagTypeByAlias() {
        String source = "# extended: true\nFeature: F\n  @Retry(maxAttempts = 3)\n  Scenario: S\n    Given x\n";

        Map<String, Object> hover = session.hover(source, source.indexOf("Retry") + 1);

        assertThat(hover).isNotNull();
        assertThat(hover.get("kind")).isEqualTo("TAG");
        assertThat(hover.get("line")).isEqualTo(3);
        assertThat(session.hover(source, 0)).isNull();
        Map<String, Object> retry = map(session.tagType("@retentar"));
        assertThat(retry.get("name")).isEqualTo("Retry");
        assertThat(session.tagType("Nope")).isNull();
    }

    @Test
    void formatsWithTheOptionsGiven() {
        String source = "Feature:  Quick\nScenario: S\nGiven x\n";

        assertThat(session.format(source, null)).isEqualTo("Feature: Quick\n\n  Scenario: S\n    Given x\n");
        assertThat(session.format(source, Map.of("indent", "    ")))
                .isEqualTo("Feature: Quick\n\n    Scenario: S\n        Given x\n");
        assertThatThrownBy(() -> session.format(source, "tabs")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesExpandsAndQueriesFeatures() {
        String source = """
                Feature: Orders
                  @smoke
                  Scenario Outline: Pay with <method>
                    Given I pay with <method>
                    Examples:
                      | method |
                      | card   |
                      | cash   |
                  Scenario: Refund
                    Given a refund
                """;

        assertThat(maps(session.parseFeatures(source))).extracting(f -> f.get("name")).containsExactly("Orders");
        Map<String, Object> expanded = maps(session.expand(source)).get(0);
        assertThat(maps(expanded.get("scenarios"))).extracting(s -> s.get("name"))
                .containsExactly("Pay with card", "Pay with cash", "Refund");
        assertThat(maps(session.query(source, "@smoke"))).extracting(s -> s.get("name"))
                .containsExactly("Pay with <method>");
        assertThat(maps(session.matchingScenarios(source, "not @smoke"))).extracting(s -> s.get("name"))
                .containsExactly("Refund");
    }

    @Test
    void editsTablesAndOutlines() {
        String table = "Feature: F\n  Scenario: S\n    Given rows\n      | a | bb |\n      | ccc | d |\n";
        int inTable = table.indexOf("| a");

        Map<String, Object> formatted = session.formatTableAt(table, inTable);
        assertThat(formatted).isNotNull();
        assertThat(session.applyEdits(table, List.of(formatted)))
                .contains("| a   | bb |\n      | ccc | d  |");
        assertThat(session.nextTableCell(table, inTable + 1)).containsKeys("row", "column", "offset", "end", "line");
        assertThat(session.insertTableRow(table, inTable)).containsKeys("offset", "end", "replacement");
        assertThat(session.formatTableAt(table, 0)).isNull();

        String outline = "Feature: F\n  Scenario Outline: S\n    Given <x>\n    Examples:\n      | x |\n      | 1 |\n";
        Map<String, Object> references = session.outlineReferences(outline, outline.indexOf("<x>") + 1);
        assertThat(references.get("name")).isEqualTo("x");
        assertThat(maps(references.get("declarations"))).hasSize(1);
        assertThat(maps(references.get("usages"))).hasSize(1);
        assertThat(session.applyEdits(outline, session.renameOutlineColumn(outline, outline.indexOf("<x>") + 1, "y")))
                .contains("Given <y>").contains("| y |");
        assertThat(session.renameOutlineColumn(outline, 0, "y")).isEmpty();
    }

    @Test
    void renamesTagsAndTheirAttributes() {
        String source = "# extended: true\n@Retry(maxAttempts = 2)\nFeature: F\n";

        assertThat(session.applyEdits(source, session.renameTag(source, "Retry", "Again")))
                .contains("@Again(maxAttempts = 2)");
        assertThat(session.applyEdits(source, session.renameTagAttribute(source, "Retry", "maxAttempts", "times")))
                .contains("@Retry(times = 2)");
    }

    @Test
    void offersAStepSkeletonForAStep() {
        String source = "Feature: F\n  Scenario: S\n    Given I have 3 apples\n";

        Map<String, Object> skeleton = session.stepSnippet(source, source.indexOf("I have"));

        assertThat(skeleton).containsKeys("kind", "pattern", "words", "parameters");
        assertThat(skeleton.get("kind")).isEqualTo("GIVEN");
    }

    @Test
    void analyzesStepExpressionsAndQueries() {
        Map<String, Object> expression = session.analyzeStepExpression("I have {int} apples", null, 3);
        assertThat(maps(expression.get("highlights"))).isNotEmpty();
        assertThat(maps(expression.get("issues"))).isNotEmpty();
        assertThat(maps(session.analyzeStepExpression("I have {int} apples", "EXPRESSION", 1).get("issues")))
                .isEmpty();
        assertThat(maps(session.analyzeStepExpression("I have {int} apples", "EXPRESSION", 2).get("issues")))
                .as("one more parameter takes a data table or DocString")
                .isEmpty();
        assertThat(maps(session.completeStepExpression("I have {", 8))).extracting(c -> c.get("label"))
                .contains("{int}");

        assertThat(maps(session.analyzeQuery("@smoke and").get("issues"))).isNotEmpty();
        assertThat(maps(session.analyzeQuery("@Retry and not @Legacy").get("issues"))).isEmpty();
        assertThat(maps(session.analyzeQuery("@smoke").get("issues"))).isEmpty();
        assertThat(maps(session(true, null).analyzeQuery("@smoke").get("issues"))).extracting(i -> i.get("code"))
                .containsExactly("QUERY_UNKNOWN_TAG");
        assertThat(maps(session.analyzeQuery("@Retry(tries = 2)").get("issues"))).extracting(i -> i.get("code"))
                .containsExactly("QUERY_UNKNOWN_ATTRIBUTE");
        assertThat(maps(session.completeQuery("@Ret", 4))).extracting(c -> c.get("label"))
                .anyMatch(label -> label.toString().contains("Retry"));
    }

    @Test
    void reportsQueriedUnknownTagsAsStrictTagsReportTheirUse() {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().tagTypes(List.of(RETRY)).build();
        PlainSession flagsAllowed = new PlainSession(new Vocabularies.Reading(vocabulary, List.of()), true, true, null);
        assertThat(maps(flagsAllowed.analyzeQuery("@smoke and @Retry").get("issues"))).isEmpty();
        assertThat(maps(flagsAllowed.analyzeQuery("@Owner (team = core)").get("issues")))
                .extracting(i -> i.get("code"))
                .containsExactly("QUERY_UNKNOWN_TAG");
    }

    @Test
    void findsTheTagAndOutlineAroundAnOffset() {
        String tag = "# extended: true\nFeature: F\n  @Retry(maxAttempts = 2)\n  Scenario: S\n";
        Map<String, Object> context = session.tagContext(tag, tag.indexOf("maxAttempts") + 3);
        assertThat(context.get("name")).isEqualTo("Retry");
        assertThat(session.tagContext(tag, 0)).isNull();

        String outline = "Feature: F\n  Scenario Outline: S\n    Given <x>\n    Examples:\n      | x |\n      | 1 |\n";
        Map<String, Object> around = session.outlineContext(outline, outline.indexOf("<x>"));
        assertThat(maps(around.get("columns"))).extracting(c -> c.get("name")).containsExactly("x");
        assertThat(session.outlineContext(outline, 0)).isNull();
    }

    @Test
    void readsVocabularyDataAndReportsItsProblems() {
        assertThat(PlainSession.readVocabulary(null).vocabulary()).isEqualTo(GherkinVocabulary.standard());

        Map<String, Object> checked = PlainSession.checkVocabulary(Map.of("format", 99));
        assertThat(maps(checked.get("problems"))).extracting(p -> p.get("code")).contains("UNSUPPORTED_FORMAT");
        assertThat(checked.get("vocabulary")).isInstanceOf(Map.class);

        PlainSession withProblems = new PlainSession(PlainSession.readVocabulary(
                Map.of("format", 1, "tagTypes", List.of(Map.of("name", 42)))), false, false, null);
        assertThat(maps(withProblems.vocabularyProblems())).extracting(p -> p.get("code")).contains("WRONG_TYPE");
        assertThat(map(PlainSession.standardVocabulary()).get("format")).isEqualTo(1);
    }

    @Test
    void indentsAndOutlinesAndListsWhatAnEditorNeeds() {
        String source = "Feature: F\n  Scenario: S\n    Given x\n      \"\"\"json\n      {}\n      \"\"\"\n";

        assertThat(session.indentAfter(source, 2)).isGreaterThan(session.indentOf(source, 1));
        Map<String, Object> outline = session.outline(source);
        assertThat(outline).containsOnlyKeys("symbols", "folds", "runTargets");
        assertThat(maps(outline.get("runTargets"))).extracting(t -> t.get("name")).contains("S");
        assertThat(maps(session.docStrings(source))).extracting(d -> d.get("contentType")).containsExactly("json");
        assertThat(session.highlights(source)).isNotEmpty();
        assertThat(session.proseRanges(source)).isNotEmpty();
        assertThat(session.document(source).text()).isEqualTo(source);
        assertPlain(List.of(outline, session.docStrings(source), session.highlights(source),
                session.inlayHints(source), session.quickFixes(source)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object value) {
        return (List<Map<String, Object>>) value;
    }

    /** Fails unless {@code value} holds only what {@code JsData.toJs} turns into JavaScript as it is. */
    private static void assertPlain(@Nullable Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof Word) {
            return;
        }
        if (value instanceof List<?> list) {
            list.forEach(PlainSessionTest::assertPlain);
            return;
        }
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, entry) -> {
                assertThat(key).isInstanceOf(String.class);
                assertPlain(entry);
            });
            return;
        }
        throw new AssertionError("Not a plain value: " + value.getClass().getName() + " " + value);
    }
}
