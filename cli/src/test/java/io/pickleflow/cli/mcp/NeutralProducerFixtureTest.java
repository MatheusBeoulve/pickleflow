package io.pickleflow.cli.mcp;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.pickleflow.cli.workspace.ProducerBindings;
import io.pickleflow.cli.workspace.ProducerReport;
import io.pickleflow.cli.workspace.WorkspaceConfig;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.interchange.bindings.Bindings;
import io.pickleflow.interchange.catalog.CodeCatalogs;
import io.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The CLI works from interchange data alone: this workspace's vocabulary is written by hand, as a producer in another
 * language would write it, and no JVM producer is involved. What the CLI answers must conform to the published schemas.
 */
class NeutralProducerFixtureTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FEATURE = "features/paying%20online.feature";

    private WorkspaceIndex index;
    private Path root;

    @BeforeEach
    void setUp() throws URISyntaxException {
        Path workspace = Path.of(Objects.requireNonNull(
                getClass().getResource("/fixtures/neutral-producer/pickleflow.json")).toURI()).getParent();
        root = workspace;
        index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));
    }

    private static Schema schema(Class<?> owner, String resource) {
        try (InputStream in = Objects.requireNonNull(owner.getResourceAsStream(resource), resource)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Error> errors(Schema schema, Object data) {
        return schema.validate(JSON.valueToTree(data));
    }

    @Test
    void theHandWrittenVocabularyConformsAndIsReadWhole() throws IOException {
        Path vocabulary = index.snapshot().vocabularySources().getFirst();

        assertThat(errors(schema(Vocabularies.class, "vocabulary.schema.json"),
                JSON.readValue(Files.readString(vocabulary), Map.class))).isEmpty();
        assertThat(index.snapshot().problems()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void diagnosticsComeInThePublishedShapeWithTheirArgumentsAndRegions() throws IOException {
        Map<String, Object> result = McpTools.call(index, McpTools.TOOL_VALIDATE_FEATURE,
                Map.of("path", "features/paying online.feature"));
        List<Map<String, Object>> diagnostics = (List<Map<String, Object>>) result.get("diagnostics");

        assertThat(errors(schema(DiagnosticReports.class, DiagnosticReports.SCHEMA),
                Map.of("format", 1, "producer", "pickleflow-cli", "diagnostics", diagnostics))).isEmpty();
        // the narrowed and the general 'the shopper pays' specialize; the two narrowed 'the cart is checked' collide
        assertThat(diagnostics).extracting(diagnostic -> diagnostic.get("code")).containsExactly(
                "gherkin/STEP_AMBIGUOUS", "gherkin/META_TAG_ATTRIBUTE_INVALID");
        assertThat(diagnostics.get(0).get("location")).isEqualTo(Map.of("uri", FEATURE,
                "region", Map.of("startLine", 7, "startColumn", 10, "endLine", 7, "endColumn", 29)));
        // the colliding definitions are named, as arrays, and related where the producer says they are declared
        assertThat((Map<String, Object>) diagnostics.get(0).get("arguments")).containsEntry("definitions",
                List.of("glue.cart_steps.web", "glue.cart_steps.desktop"));
        assertThat((List<Map<String, Object>>) diagnostics.get(0).get("related"))
                .extracting(related -> related.get("location"))
                .containsExactly(
                        Map.of("uri", "glue/cart_steps.py",
                                "region", Map.of("startLine", 3, "startColumn", 1, "endLine", 3, "endColumn", 1)),
                        Map.of("uri", "glue/cart_steps.py",
                                "region", Map.of("startLine", 9, "startColumn", 1, "endLine", 9, "endColumn", 1)));
        assertThat(diagnostics.get(1)).containsEntry("severity", "ERROR");
        assertThat((Map<String, Object>) diagnostics.get(1).get("arguments")).containsEntry("tag", "Retry")
                .containsEntry("attribute", "mode").containsEntry("allowed", List.of("FAST", "FULL"))
                .containsEntry("found", "SLOW");
        assertThat(diagnostics.get(1).get("location")).isEqualTo(Map.of("uri", FEATURE,
                "region", Map.of("startLine", 9, "startColumn", 26, "endLine", 9, "endColumn", 30)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aStepNarrowedAwayIsFilteredOutAndPointsAtTheFilters() throws IOException {
        Map<String, @Nullable Object> arguments = Map.of("content",
                "Feature: F\n  @mobile\n  Scenario: S\n    Then the cart is checked\n");

        Map<String, Object> result = McpTools.call(index, McpTools.TOOL_VALIDATE_FEATURE, arguments);
        List<Map<String, Object>> diagnostics = (List<Map<String, Object>>) result.get("diagnostics");

        assertThat(diagnostics).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic).containsEntry("code", "gherkin/STEP_FILTERED_OUT")
                    .containsEntry("severity", "WARNING");
            assertThat((Map<String, Object>) diagnostic.get("arguments"))
                    .containsEntry("definitions", List.of("glue.cart_steps.web", "glue.cart_steps.desktop"))
                    .containsEntry("filters", List.of("@web", "not @mobile"));
            assertThat((List<Map<String, Object>>) diagnostic.get("related"))
                    .extracting(related -> related.get("message"))
                    .containsExactly("step definition glue.cart_steps.web, narrowed by @web",
                            "step definition glue.cart_steps.desktop, narrowed by not @mobile");
        });
        // a new definition would not fix it, so none is suggested
        assertThat((List<?>) result.get("stepSnippets")).isNullOrEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void anAmbiguousStepGetsNoSuggestedDefinition() throws IOException {
        Map<String, Object> result = McpTools.call(index, McpTools.TOOL_VALIDATE_FEATURE,
                Map.of("content", "Feature: F\n  @web\n  Scenario: S\n    Then the cart is checked\n"));

        assertThat((List<Map<String, Object>>) result.get("diagnostics"))
                .extracting(diagnostic -> diagnostic.get("code")).containsExactly("gherkin/STEP_AMBIGUOUS");
        assertThat((List<?>) result.get("stepSnippets")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aProducersReportIsServedInItsOwnCodesWithWorkspacePlacesAndFreshness() throws IOException {
        Path collector = index.snapshot().reports().stream().map(report -> report.file())
                .filter(file -> file.endsWith("collector.json")).findFirst().orElseThrow();
        assertThat(errors(schema(DiagnosticReports.class, DiagnosticReports.SCHEMA),
                JSON.readValue(Files.readString(collector), Map.class))).isEmpty();

        Map<String, Object> result = McpTools.call(index, McpTools.TOOL_PRODUCER_DIAGNOSTICS, Map.of());
        List<Map<String, Object>> reports = (List<Map<String, Object>>) result.get("reports");

        assertThat(reports).extracting(report -> report.get("freshness")).containsExactly("CURRENT", "STALE");
        List<Map<String, Object>> diagnostics = (List<Map<String, Object>>) reports.get(0).get("diagnostics");
        assertThat(diagnostics).extracting(diagnostic -> diagnostic.get("code"))
                .containsExactly("py/STEP_PARAMETER_UNANNOTATED", "gherkin/STEP_UNIMPLEMENTED");
        // relative to the report in it, relative to the workspace root in the reply
        assertThat((Map<String, Object>) diagnostics.get(0).get("location")).containsEntry("uri", "glue/pay_steps.py");
        assertThat((Map<String, Object>) diagnostics.get(0).get("arguments"))
                .containsEntry("accepted", List.of("int", "str"));

        Map<String, @Nullable Object> filter = Map.of("owner", "py", "path", "glue/pay_steps.py");
        List<Map<String, Object>> filtered = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_PRODUCER_DIAGNOSTICS, filter).get("reports");
        assertThat((List<?>) filtered.get(0).get("diagnostics")).hasSize(1);
        assertThat((List<?>) filtered.get(1).get("diagnostics")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aScenarioIsExplainedWithTheDefinitionsItRunsAndWhatProducersSaidOfThem() throws IOException {
        Map<String, Object> elsewhere = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO,
                Map.of("path", "features/paying online.feature", "name", "Elsewhere"));

        assertThat(elsewhere).containsEntry("scenario", "Elsewhere").containsEntry("line", 10);
        List<Map<String, Object>> steps = (List<Map<String, Object>>) elsewhere.get("steps");
        assertThat(steps).singleElement().satisfies(step -> assertThat(step)
                .containsEntry("definition", "glue.pay_steps.anyway").doesNotContainKey("problems"));
        // the producer's diagnostic in the definition's source comes with it, though the CLI knows no Python
        Map<String, Object> anyway = ((List<Map<String, Object>>) elsewhere.get("definitions")).getFirst();
        assertThat((Map<String, Object>) anyway.get("source")).containsEntry("uri", "glue/pay_steps.py");
        assertThat((List<Map<String, Object>>) anyway.get("producerDiagnostics"))
                .extracting(diagnostic -> diagnostic.get("code")).containsExactly("py/STEP_PARAMETER_UNANNOTATED");
        assertThat((List<Map<String, Object>>) elsewhere.get("diagnostics"))
                .extracting(diagnostic -> diagnostic.get("code")).containsExactly("gherkin/META_TAG_ATTRIBUTE_INVALID");

        // any line of a scenario, its tags', names it; an ambiguous step names the definitions it is fixed in
        Map<String, Object> browser = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO,
                Map.of("path", "features/paying online.feature", "line", 4));
        assertThat(browser).containsEntry("scenario", "In the browser");
        assertThat((List<Map<String, Object>>) browser.get("tags")).singleElement()
                .satisfies(tag -> assertThat(tag).containsEntry("tag", "@web").containsEntry("on", "scenario"));
        Map<String, Object> checked = ((List<Map<String, Object>>) browser.get("steps")).get(1);
        assertThat(checked).doesNotContainKey("definition")
                .containsEntry("problems", List.of("gherkin/STEP_AMBIGUOUS"))
                .containsEntry("candidates", List.of("glue.cart_steps.web", "glue.cart_steps.desktop"));
        assertThat((List<Map<String, Object>>) browser.get("definitions")).extracting(definition -> definition.get("id"))
                .containsExactly("glue.pay_steps.in_the_browser", "glue.cart_steps.web", "glue.cart_steps.desktop");
        Schema diagnostics = schema(DiagnosticReports.class, DiagnosticReports.SCHEMA);
        Map<String, Object> report = Map.of("format", 1, "producer", "explain", "diagnostics",
                browser.get("diagnostics"));
        assertThat(errors(diagnostics, report)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aProblemIsExplainedByItsCatalogWithItsFixesAndTheDefinitionsItNames() throws IOException {
        Map<String, Object> ambiguous = McpTools.call(index, McpTools.TOOL_EXPLAIN_PROBLEM,
                Map.of("path", "features/paying online.feature", "line", 7));
        Map<String, Object> problem = ((List<Map<String, Object>>) ambiguous.get("problems")).getFirst();
        assertThat((Map<String, Object>) problem.get("diagnostic")).containsEntry("code", "gherkin/STEP_AMBIGUOUS");
        assertThat((Map<String, Object>) problem.get("explanation")).containsKeys("summary", "arguments");
        assertThat(problem).containsEntry("scenarios", List.of("In the browser"));
        assertThat((List<Map<String, Object>>) problem.get("definitions")).extracting(definition -> definition.get("where"))
                .containsExactly("@web", "not @mobile");

        Map<String, Object> invalid = ((List<Map<String, Object>>) McpTools.call(index, McpTools.TOOL_EXPLAIN_PROBLEM,
                Map.of("path", "features/paying online.feature", "line", 9)).get("problems")).getFirst();
        assertThat((Map<String, Object>) invalid.get("diagnostic"))
                .containsEntry("code", "gherkin/META_TAG_ATTRIBUTE_INVALID");
        // SLOW is like no constant of Mode, so each is offered and none preferred
        assertThat((List<Map<String, Object>>) invalid.get("quickFixes"))
                .extracting(fix -> fix.get("title"), fix -> fix.get("preferred"))
                .containsExactly(tuple("Replace mode 'SLOW' with FAST", false),
                        tuple("Replace mode 'SLOW' with FULL", false));
        Map<String, Object> misspelled = ((List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_EXPLAIN_PROBLEM, Map.of("content", """
                        # extended: true
                        Feature: Paying online
                          @Retry(max = 3, mood = FAST)
                          Scenario: Elsewhere
                        """, "line", 3)).get("problems")).getFirst();
        assertThat((List<Map<String, Object>>) misspelled.get("quickFixes")).extracting(fix -> fix.get("title"))
                .anySatisfy(title -> assertThat(title.toString()).contains("mode"));

        // a producer's source, in a language the CLI does not know, is explained by the producer's catalog
        Map<String, Object> python = ((List<Map<String, Object>>) McpTools.call(index, McpTools.TOOL_EXPLAIN_PROBLEM,
                Map.of("path", "glue/pay_steps.py", "line", 21)).get("problems")).getFirst();
        assertThat(python).containsEntry("freshness", "CURRENT");
        assertThat((Map<String, Object>) python.get("explanation")).containsEntry("name", "STEP_PARAMETER_UNANNOTATED");
        assertThat((List<?>) McpTools.call(index, McpTools.TOOL_EXPLAIN_PROBLEM,
                Map.of("path", "glue/pay_steps.py", "line", 22)).get("problems")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBackgroundStepIsExplainedForEachScenarioItRunsIn() throws IOException {
        String feature = """
                # extended: true
                Feature: Paying
                  Background:
                    Then the cart is checked

                  @web
                  Scenario: In the browser
                    When the shopper pays

                  @mobile
                  Scenario: On the phone
                    When the shopper pays
                """;
        List<Map<String, Object>> problems = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_EXPLAIN_PROBLEM, Map.of("content", feature, "line", 4)).get("problems");

        assertThat(problems).extracting(problem -> ((Map<String, Object>) problem.get("diagnostic")).get("code"),
                        problem -> problem.get("scenarios"))
                .containsExactly(tuple("gherkin/STEP_AMBIGUOUS", List.of("In the browser")),
                        tuple("gherkin/STEP_FILTERED_OUT", List.of("On the phone")));
        Map<String, Object> phone = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO,
                Map.of("content", feature, "name", "On the phone"));
        assertThat(((List<Map<String, Object>>) phone.get("steps")).getFirst())
                .containsEntry("in", "feature background")
                .containsEntry("problems", List.of("gherkin/STEP_FILTERED_OUT"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTagValueOnlyARunKnowsIsMarkedAsCheckedAsWritten() throws IOException {
        Map<String, Object> explained = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO, Map.of("content", """
                # extended: true
                Feature: Paying online
                  @Retry(max = "${retries:3}", mode = "#{fast ? 'FAST' : 'FULL'}")
                  Scenario: Elsewhere
                    When the shopper pays
                """, "name", "Elsewhere"));

        assertThat((List<?>) explained.get("diagnostics")).as("deferred to the run, not reported").isEmpty();
        Map<String, Object> retry = ((List<Map<String, Object>>) explained.get("tags")).getFirst();
        List<Map<String, Object>> runtime = (List<Map<String, Object>>) retry.get("runtimeValues");
        assertThat(runtime).hasSize(2);
        assertThat(runtime.getFirst()).containsEntry("attribute", "max").containsEntry("variable", "retries")
                .containsEntry("default", "3").containsEntry("known", false).containsKey("checked");
        assertThat(runtime.get(1)).containsEntry("attribute", "mode")
                .containsEntry("expression", "fast ? 'FAST' : 'FULL'").doesNotContainKey("variable");
    }

    @Test
    @SuppressWarnings("unchecked")
    void codesAreExplainedFromGherkinsCatalogAndTheProducersOwn() throws IOException {
        Map<String, Object> result = McpTools.call(index, McpTools.TOOL_PROBLEM_CODES,
                Map.of("code", "gherkin/STEP_FILTERED_OUT"));

        assertThat((List<String>) result.get("owners")).containsExactly("gherkin", "py");
        Map<String, Object> filtered = ((List<Map<String, Object>>) result.get("codes")).getFirst();
        assertThat(filtered).containsEntry("severity", "WARNING");
        assertThat((List<Map<String, Object>>) filtered.get("arguments")).extracting(argument -> argument.get("name"))
                .containsExactly("text", "definitions", "filters");
        assertThat(((List<Map<String, Object>>) filtered.get("arguments")).get(1)).containsEntry("list", true);

        // every code the producer reports is explained by its own catalog, though the CLI knows no Python
        List<Map<String, Object>> reports = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_PRODUCER_DIAGNOSTICS, Map.of()).get("reports");
        for (Map<String, Object> diagnostic : (List<Map<String, Object>>) reports.getFirst().get("diagnostics")) {
            List<?> explained = (List<?>) McpTools.call(index, McpTools.TOOL_PROBLEM_CODES,
                    Map.of("code", diagnostic.get("code"))).get("codes");
            assertThat(explained).as(String.valueOf(diagnostic.get("code"))).hasSize(1);
        }
        assertThat(errors(schema(CodeCatalogs.class, CodeCatalogs.SCHEMA), JSON.readValue(
                Files.readString(root.resolve("catalogs/py.json")), Map.class))).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTextGivenInlineHasRegionsButNoUri() throws IOException {
        Map<String, @Nullable Object> arguments = Map.of("content",
                "Feature: F\n  @web\n  Scenario: S\n    Then the cart is checked\n");

        List<Map<String, Object>> diagnostics = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_VALIDATE_FEATURE, arguments).get("diagnostics");

        assertThat(diagnostics).singleElement().satisfies(diagnostic -> assertThat(diagnostic.get("location"))
                .isEqualTo(Map.of("region", Map.of("startLine", 4, "startColumn", 10, "endLine", 4,
                        "endColumn", 29))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void whereEachDefinitionIsDeclaredIsShownAsTheProducerWroteIt() throws IOException {
        List<Map<String, Object>> steps = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_SEARCH_STEPS, Map.of("query", "shopper")).get("steps");
        List<Map<String, Object>> tags = (List<Map<String, Object>>) McpTools.call(index,
                McpTools.TOOL_LIST_TAGS, Map.of("query", "Retry")).get("tags");

        assertThat(steps).extracting(step -> step.get("source")).containsExactly(
                Map.of("uri", "glue/pay_steps.py", "line", 12, "column", 5, "symbol", "pay_steps.in_the_browser"),
                Map.of("uri", "glue/pay_steps.py", "line", 20, "column", 5, "symbol", "pay_steps.anyway"));
        assertThat(tags).singleElement().satisfies(tag -> assertThat(tag.get("source"))
                .isEqualTo(Map.of("uri", "glue/tags.py", "line", 7, "column", 1, "symbol", "Retry")));
    }

    @Test
    void theBindingsDocumentIsReadAsWrittenSkippingWhatALaterVersionAdds() {
        ProducerBindings document = index.snapshot().bindings().getFirst();

        assertThat(document.producer()).isEqualTo("a Python collector");
        assertThat(document.freshness()).isEqualTo(ProducerReport.Freshness.CURRENT);
        assertThat(document.problems()).singleElement().asString().startsWith("bindings[9]:");
        // its sources are named as the CLI names places, relative to the workspace
        assertThat(document.bindings().getFirst().source()).isEqualTo(
                new Bindings.Source("glue/hooks.py", 4, 1, "hooks.with_browser"));
        assertThat(errors(schema(Bindings.class, Bindings.SCHEMA),
                new Bindings(document.producer(), "", document.bindings()).write())).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void explainingAScenarioTellsWhatWrapsAndConstrainsIt() throws IOException {
        Map<String, Object> browser = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO,
                Map.of("path", "features/paying online.feature", "name", "In the browser"));
        List<Map<String, Object>> bindings = (List<Map<String, Object>>) browser.get("bindings");

        // the scenario around of its directory, the run's whatever its query, the observer and the pool of its tag;
        // not the feature around, as the feature is not @web, nor the policy of a tag it lacks; by kind, as the
        // schema lists them, and outermost first
        assertThat(bindings).extracting(binding -> binding.get("id")).containsExactly(
                "hooks.with_browser", "hooks.start_server", "hooks.log", "config.broken", "web");
        assertThat(bindings.getFirst()).containsEntry("producer", "a Python collector")
                .containsEntry("source", Map.of("uri", "glue/hooks.py", "line", 4, "column", 1,
                        "symbol", "hooks.with_browser"))
                .doesNotContainKeys("stale", "onlyIfFeatureIn");
        // a query no reader can parse stops the run, so the binding is told of rather than left out
        assertThat(bindings.get(3).get("invalidQuery")).asString().startsWith("@(:");

        Map<String, Object> elsewhere = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO,
                Map.of("path", "features/paying online.feature", "name", "Elsewhere"));
        assertThat((List<Map<String, Object>>) elsewhere.get("bindings")).extracting(binding -> binding.get("id"))
                .containsExactly("hooks.start_server", "hooks.log", "Retry", "config.broken");

        // a scenario given as text has no directory: what only some directories have says which
        Map<String, Object> unplaced = McpTools.call(index, McpTools.TOOL_EXPLAIN_SCENARIO, Map.of("content",
                "Feature: Paying online\n\n  @web\n  Scenario: In the browser\n    When the shopper pays\n",
                "line", 4));
        assertThat((List<Map<String, Object>>) unplaced.get("bindings"))
                .filteredOn(binding -> binding.containsKey("onlyIfFeatureIn"))
                .extracting(binding -> binding.get("id"), binding -> binding.get("onlyIfFeatureIn"))
                .containsExactly(tuple("hooks.with_browser", List.of("features")),
                        tuple("checkout.hooks.cart", List.of("checkout")));
    }
}
