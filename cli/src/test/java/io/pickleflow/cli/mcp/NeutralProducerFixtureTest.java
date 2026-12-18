package io.pickleflow.cli.mcp;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.pickleflow.cli.workspace.WorkspaceConfig;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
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
}
