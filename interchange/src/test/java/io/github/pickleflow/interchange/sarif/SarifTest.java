package io.github.pickleflow.interchange.sarif;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/** Interchange diagnostics become a SARIF 2.1.0 log the published SARIF schema takes. */
class SarifTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void diagnosticsBecomeSarifResultsWithRulesFromTheirCatalogs() throws IOException {
        DiagnosticReport.Location step = new DiagnosticReport.Location("features/paying%20online.feature",
                new DiagnosticReport.Region(7, 10, 7, 29));
        DiagnosticReport.Diagnostic ambiguous = new DiagnosticReport.Diagnostic("gherkin/STEP_AMBIGUOUS",
                DiagnosticReport.Severity.ERROR, "Step 'the cart is checked' matches more than one step definition",
                step, Map.of("text", "the cart is checked"),
                List.of(new DiagnosticReport.Related(new DiagnosticReport.Location("glue/cart_steps.py",
                        new DiagnosticReport.Region(3, 1, 3, 1)), "step definition glue.cart_steps.web")),
                Map.of("definitions", List.of("glue.cart_steps.web", "glue.cart_steps.desktop")));
        DiagnosticReport.Diagnostic unannotated = new DiagnosticReport.Diagnostic("py/STEP_PARAMETER_UNANNOTATED",
                DiagnosticReport.Severity.INFORMATION, "Parameter 'amount' has no type",
                new DiagnosticReport.Location("glue/pay_steps.py", null), Map.of(), List.of(), Map.of());
        DiagnosticReport.Diagnostic inline = new DiagnosticReport.Diagnostic("gherkin/NO_FEATURE",
                DiagnosticReport.Severity.WARNING, "No feature", null, Map.of(), List.of(), Map.of());
        CodeCatalog gherkin = new CodeCatalog("gherkin", List.of(new CodeCatalog.Code("STEP_AMBIGUOUS",
                DiagnosticReport.Severity.ERROR, "A step matching more than one definition", "", List.of())));

        Map<String, Object> log = Sarif.log("file:///work/shop/", List.of(
                new Sarif.Run("PickleFlow", List.of(gherkin), List.of(ambiguous, inline, ambiguous)),
                new Sarif.Run("hand-written Python collector", List.of(), List.of(unannotated))));

        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/sarif/sarif-schema-2.1.0.json"))) {
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7).getSchema(in)
                    .validate(JSON.valueToTree(log))).isEmpty();
        }
        Map<String, Object> pickleflow = ((List<Map<String, Object>>) log.get("runs")).getFirst();
        Map<String, Object> driver = (Map<String, Object>) ((Map<String, Object>) pickleflow.get("tool")).get("driver");
        assertThat((List<Map<String, Object>>) driver.get("rules")).extracting(rule -> rule.get("id"))
                .as("a rule a code").containsExactly("gherkin/STEP_AMBIGUOUS", "gherkin/NO_FEATURE");
        assertThat(((List<Map<String, Object>>) driver.get("rules")).getFirst())
                .containsEntry("shortDescription", Map.of("text", "A step matching more than one definition"));
        List<Map<String, Object>> results = (List<Map<String, Object>>) pickleflow.get("results");
        assertThat(results).extracting(result -> result.get("ruleIndex")).containsExactly(0, 1, 0);
        assertThat(results.get(1)).as("a text that is no file has no place").doesNotContainKey("locations");
        Map<String, Object> artifact = (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>)
                results.getFirst().get("locations")).getFirst().get("physicalLocation")).get("artifactLocation");
        assertThat(artifact).containsEntry("uri", "features/paying%20online.feature")
                .containsEntry("uriBaseId", Sarif.BASE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void distinguishesRelativePathsWithColonsFromAbsoluteAndRootedUris() {
        DiagnosticReport.Diagnostic relativeColon = new DiagnosticReport.Diagnostic("gherkin/NO_FEATURE",
                DiagnosticReport.Severity.WARNING, "Relative with colon",
                new DiagnosticReport.Location("features/a:b.feature", null), Map.of(), List.of(), Map.of());
        DiagnosticReport.Diagnostic rooted = new DiagnosticReport.Diagnostic("gherkin/NO_FEATURE",
                DiagnosticReport.Severity.WARNING, "Rooted path",
                new DiagnosticReport.Location("/abs/path.feature", null), Map.of(), List.of(), Map.of());

        Map<String, Object> log = Sarif.log("file:///work/shop/", List.of(
                new Sarif.Run("PickleFlow", List.of(), List.of(relativeColon, rooted))));
        List<Map<String, Object>> results = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) log.get("runs")).getFirst().get("results");

        Map<String, Object> relativeArtifact = (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>)
                results.get(0).get("locations")).getFirst().get("physicalLocation")).get("artifactLocation");
        Map<String, Object> rootedArtifact = (Map<String, Object>) ((Map<String, Object>) ((List<Map<String, Object>>)
                results.get(1).get("locations")).getFirst().get("physicalLocation")).get("artifactLocation");

        assertThat(relativeArtifact).containsEntry("uriBaseId", Sarif.BASE);
        assertThat(rootedArtifact).doesNotContainKey("uriBaseId");
    }
}
