package io.github.pickleflow.conformance;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.AT;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.container;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.failure;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.outcome;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.passed;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.step;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConformanceCheckerTest {

    private static final PlanNode FIRST = step("a.feature:4", "Given a step that passes", 4);
    private static final PlanNode SECOND = step("a.feature:5", "Then a step that fails with \"boom\"", 5);
    private static final PlanNode SCENARIO = container(Kind.SCENARIO, "a.feature:3", "S", 3, List.of(FIRST, SECOND));
    private static final PlanNode FEATURE = container(Kind.FEATURE, "a.feature", "F", 1, List.of(SCENARIO));

    private static final List<RunEvent> EVENTS = List.of(
            new Plan("test", run(List.of(FEATURE)), AT),
            new NodeStarted("a.feature:3", AT),
            new NodeStarted("a.feature:3", AT),
            new NodeStarted("a.feature:4", AT),
            new NodeCompleted("a.feature:4", passed(1), AT),
            new NodeCompleted("a.feature:3", outcome(Status.FAILED, failure("boom"), 2), AT),
            new NodeCompleted("a.feature", passed(3), AT),
            new NodeCompleted("run", passed(3), AT));

    private static ExpectedNode node(Kind kind, @Nullable String name, Status status, @Nullable String failure,
                                     ExpectedNode... children) {
        return new ExpectedNode(kind, name, status, null, failure, List.of(children));
    }

    private static ExpectedNode expected(Status second, String failure) {
        return node(Kind.RUN, null, Status.PASSED, null,
                node(Kind.FEATURE, "F", Status.PASSED, null,
                        node(Kind.SCENARIO, "S", Status.FAILED, failure,
                                node(Kind.STEP, "Given a step that passes", Status.PASSED, null),
                                node(Kind.STEP, "Then a step that fails with \"boom\"", second, null))));
    }

    @Test
    void aRunConformsWhenItsNodesEndAsExpectedAndANodeThatNeverCompletedIsSkipped() {
        ExpectedNode observed = Conformance.observed(EVENTS);

        assertThat(Conformance.differences(expected(Status.SKIPPED, "boom"), observed)).isEmpty();
        ExpectedNode scenario = observed.children().get(0).children().get(0);
        assertThat(scenario.attempts()).as("counted from its starts").isEqualTo(2);
        assertThat(scenario.children().get(0).attempts()).isEqualTo(1);
        assertThat(scenario.children().get(1).attempts()).as("never started").isZero();
        assertThat(Conformance.write(observed)).containsEntry("kind", "RUN").containsEntry("status", "PASSED");
    }

    @Test
    void tellsOfEachDifferenceWithWhereItIs() {
        ExpectedNode observed = Conformance.observed(EVENTS);

        assertThat(Conformance.differences(expected(Status.FAILED, "bang"), observed)).containsExactly(
                "run > FEATURE 'F' > SCENARIO 'S': expected the failure 'bang' but was 'boom'",
                "run > FEATURE 'F' > SCENARIO 'S' > STEP 'Then a step that fails with \"boom\"': expected FAILED but"
                        + " was SKIPPED");

        ExpectedNode renamed = node(Kind.RUN, null, Status.PASSED, null,
                node(Kind.FEATURE, "G", Status.PASSED, null), node(Kind.FEATURE, "H", Status.PASSED, null));
        assertThat(Conformance.differences(renamed, observed)).containsExactly(
                "run > FEATURE 'G': expected the name 'G' but was 'F'",
                "run > FEATURE 'G': did not expect SCENARIO 'S'",
                "run: expected FEATURE 'H', which the run lacks");

        ExpectedNode wrongKind = node(Kind.RUN, null, Status.PASSED, null, node(Kind.RULE, null, Status.PASSED, null));
        assertThat(Conformance.differences(wrongKind, observed))
                .containsExactly("run > RULE: expected a RULE but was a FEATURE");
        assertThatThrownBy(() -> Conformance.observed(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyListedCaseReads() throws IOException {
        List<?> names = (List<?>) json(Conformance.INDEX);
        assertThat(names).isNotEmpty();
        for (Object name : names) {
            ConformanceCase read = ConformanceCase.read((String) name, json(Conformance.CASES + name + "/case.json"));
            assertThat(read.description()).isNotBlank();
            for (String feature : read.features()) {
                assertThat(ConformanceCheckerTest.class.getClassLoader()
                        .getResource(Conformance.CASES + name + "/" + feature)).as(feature).isNotNull();
            }
        }
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCaseReadsItsQueryIfItHasOne() {
        Map<String, Object> run = Map.of("kind", "RUN", "status", "PASSED");
        assertThat(ConformanceCase.read("x", Map.of("format", 1, "description", "d", "features", List.of("x.feature"),
                "query", "@smoke", "run", run)).query()).isEqualTo("@smoke");
        assertThat(ConformanceCase.read("x", Map.of("format", 1, "description", "d", "features", List.of("x.feature"),
                "run", run)).query()).isNull();
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "query", 1, "run", run)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aValidationCaseReadsItsVocabularyStrictnessAndDiagnostics() {
        ConformanceCase read = ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "vocabulary", "vocabulary.json",
                "strictTags", Map.of("severity", "WARNING", "allowFlags", true),
                "vocabularyProblems", List.of(Map.of("code", "INVALID", "path", "stepTypes[0].pattern")),
                "diagnostics", List.of(Map.of("code", "gherkin/META_TAG_UNKNOWN", "severity", "WARNING", "line", 5,
                        "column", 3, "arguments", Map.of("tag", "smoke", "types", List.of("A", "B"))))));
        assertThat(read.run()).isNull();
        assertThat(read.validation()).isEqualTo(new Validation("vocabulary.json", false,
                new Validation.StrictTags("WARNING", true),
                List.of(new Validation.VocabularyProblem("INVALID", "stepTypes[0].pattern")),
                List.of(new ExpectedDiagnostic("x.feature", "gherkin/META_TAG_UNKNOWN",
                "WARNING", 5, 3, Map.of("tag", "smoke", "types", List.of("A", "B"))))));
        assertThat(ConformanceCase.read("x", Map.of("format", 1, "description", "d", "features", List.of("x.feature"),
                "vocabulary", "vocabulary.json", "diagnostics", List.of())).validation())
                .isEqualTo(new Validation("vocabulary.json", false, null, List.of(), List.of()));
        assertThat(Objects.requireNonNull(ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "vocabulary", "vocabulary.json", "noFile", true,
                "diagnostics", List.of())).validation()).noFile()).isTrue();
    }

    @Test
    void aCaseIsEitherARunOrAValidation() {
        Map<String, Object> run = Map.of("kind", "RUN", "status", "PASSED");
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "run", run, "vocabulary", "v.json", "diagnostics", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
        Map<String, Object> unknown = Map.of("code", "gherkin/META_TAG_UNKNOWN", "severity", "ERROR", "line", 1,
                "column", 1);
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("a.feature", "b.feature"), "vocabulary", "v.json", "diagnostics", List.of(unknown))))
                .isInstanceOf(IllegalArgumentException.class);
        Map<String, Object> elsewhere = new HashMap<>(unknown);
        elsewhere.put("file", "c.feature");
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("a.feature", "b.feature"), "vocabulary", "v.json", "diagnostics", List.of(elsewhere))))
                .isInstanceOf(IllegalArgumentException.class);
        Map<String, Object> inB = new HashMap<>(unknown);
        inB.put("file", "b.feature");
        assertThat(Objects.requireNonNull(ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("a.feature", "b.feature"), "vocabulary", "v.json", "diagnostics", List.of(inB)))
                .validation()).diagnostics().getFirst().file()).isEqualTo("b.feature");
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "vocabulary", "v.json", "strictTags", Map.of("severity", "INFO"),
                "diagnostics", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void diagnosticsDifferWhenOneIsMissingOrExtraAndAgreeOnTheArgumentsACaseGives() {
        ExpectedDiagnostic unknown = new ExpectedDiagnostic("x.feature", "gherkin/META_TAG_UNKNOWN", "ERROR", 5, 3,
                Map.of("tag", "smoke"));
        ExpectedDiagnostic found = new ExpectedDiagnostic("x.feature", "gherkin/META_TAG_UNKNOWN", "ERROR", 5, 3,
                Map.of("tag", "smoke", "more", "x"));
        assertThat(Conformance.diagnosticDifferences(List.of(unknown), List.of(found))).isEmpty();
        assertThat(Conformance.diagnosticDifferences(List.of(unknown), List.of()))
                .containsExactly("expected ERROR gherkin/META_TAG_UNKNOWN at x.feature:5:3 {tag=smoke}, "
                        + "which the host did not find");
        ExpectedDiagnostic warning = new ExpectedDiagnostic("x.feature", "gherkin/META_TAG_UNKNOWN", "WARNING", 5, 3, Map.of());
        assertThat(Conformance.diagnosticDifferences(List.of(), List.of(warning)))
                .containsExactly("did not expect WARNING gherkin/META_TAG_UNKNOWN at x.feature:5:3");
        assertThat(Conformance.diagnosticDifferences(List.of(unknown), List.of(warning))).hasSize(2);
    }

    @Test
    void aCaseRunsOneFeatureAtOnceUnlessItSaysHowMany() {
        Map<String, Object> run = Map.of("kind", "RUN", "status", "PASSED");
        assertThat(ConformanceCase.read("x", Map.of("format", 1, "description", "d", "features", List.of("x.feature"),
                "run", run)).parallelism()).isEqualTo(1);
        assertThat(ConformanceCase.read("x", Map.of("format", 1, "description", "d", "features", List.of("x.feature"),
                "parallelism", 4, "run", run)).parallelism()).isEqualTo(4);
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "parallelism", 0, "run", run)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConformanceCase.read("x", Map.of("format", 1, "description", "d",
                "features", List.of("x.feature"), "parallelism", 1.5, "run", run)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static @Nullable Object json(String resource) throws IOException {
        try (InputStream in = Objects.requireNonNull(
                ConformanceCheckerTest.class.getClassLoader().getResourceAsStream(resource), resource);
             JsonReader reader = Json.createReader(in)) {
            return plain(reader.readValue());
        }
    }

    private static @Nullable Object plain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, plain(item)));
                yield map;
            }
            case ARRAY -> {
                List<@Nullable Object> list = new ArrayList<>();
                ((JsonArray) value).forEach(item -> list.add(plain(item)));
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> ((JsonNumber) value).numberValue();
            case TRUE -> true;
            case FALSE -> false;
            case NULL -> null;
        };
    }
}
