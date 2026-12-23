package io.github.pickleflow.interchange.diagnostic;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@link DiagnosticReports} writes is the shape {@code diagnostics.schema.json} publishes. */
class DiagnosticReportsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Schema SCHEMA = schema();

    private static Schema schema() {
        try (InputStream in = Objects.requireNonNull(
                DiagnosticReports.class.getResourceAsStream(DiagnosticReports.SCHEMA), DiagnosticReports.SCHEMA)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Error> errors(Object data) {
        return SCHEMA.validate(JSON.valueToTree(data));
    }

    private static final DiagnosticReport.Location AT = new DiagnosticReport.Location("features/paying%20online.feature",
            new DiagnosticReport.Region(15, 10, 15, 29));

    @Test
    void aReportIsWrittenInThePublishedShape() {
        DiagnosticReport report = new DiagnosticReport("pickleflow-indexer", "abc", List.of(
                new DiagnosticReport.Diagnostic("gherkin/STEP_AMBIGUOUS", DiagnosticReport.Severity.ERROR,
                        "Step 'the cart is checked' matches more than one step definition", AT,
                        Map.of("text", "the cart is checked"),
                        List.of(new DiagnosticReport.Related(new DiagnosticReport.Location("src/Cart.py",
                                new DiagnosticReport.Region(3, 1, 3, 1)), "one definition"))),
                new DiagnosticReport.Diagnostic("jvm/GLUE_WHERE_INVALID", DiagnosticReport.Severity.WARNING,
                        "nowhere in particular", null, Map.of(), List.of())));

        Map<String, Object> data = DiagnosticReports.write(report);

        assertThat(errors(data)).isEmpty();
        assertThat(data).containsEntry("format", 1).containsEntry("producer", "pickleflow-indexer")
                .containsEntry("fingerprint", "abc");
        assertThat(DiagnosticReports.write(report.diagnostics().get(1)))
                .as("what a diagnostic does not have is left out")
                .containsOnlyKeys("code", "severity", "message");
    }

    @Test
    void aReportWrittenReadsBackWhole() {
        DiagnosticReport report = new DiagnosticReport("a-python-producer", "sha256:1", List.of(
                new DiagnosticReport.Diagnostic("gherkin/STEP_FILTERED_OUT", DiagnosticReport.Severity.WARNING,
                        "filtered out", AT, Map.of("text", "x"),
                        List.of(new DiagnosticReport.Related(new DiagnosticReport.Location("../src/a.py", null),
                                "a definition")),
                        Map.of("definitions", List.of("a.web", "a.desktop"), "filters", List.of("@web", "a, b"))),
                new DiagnosticReport.Diagnostic("py/GLUE_BROKEN", DiagnosticReport.Severity.ERROR, "broken", null,
                        Map.of(), List.of())));

        DiagnosticReports.Reading reading = DiagnosticReports.read(JSON.readValue(
                JSON.writeValueAsString(DiagnosticReports.write(report)), Object.class));

        assertThat(reading.problems()).isEmpty();
        assertThat(reading.report()).isEqualTo(report);
    }

    @Test
    void aReaderSkipsWhatItCannotReadAndIgnoresWhatItDoesNotKnow() {
        Map<String, Object> data = Map.of("format", 1, "producer", "p", "later", true, "diagnostics", List.of(
                Map.of("code", "p/GOOD", "severity", "ERROR", "message", "good", "later", List.of()),
                Map.of("code", "no owner", "severity", "ERROR", "message", "bad")));

        DiagnosticReports.Reading reading = DiagnosticReports.read(data);

        assertThat(reading.report().diagnostics()).extracting(DiagnosticReport.Diagnostic::code)
                .containsExactly("p/GOOD");
        assertThat(reading.problems()).singleElement().asString().startsWith("diagnostics[1]: ");
        assertThatThrownBy(() -> DiagnosticReports.read(Map.of("format", 2, "producer", "p", "diagnostics",
                List.of()))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("format");
    }

    @Test
    void anInlineTextHasARegionButNoUri() {
        Map<String, Object> diagnostic = DiagnosticReports.write(new DiagnosticReport.Diagnostic(
                "gherkin/STEP_UNIMPLEMENTED", DiagnosticReport.Severity.WARNING, "No step definition matches 'x'",
                new DiagnosticReport.Location(null, new DiagnosticReport.Region(2, 5, 2, 6)), Map.of(), List.of()));

        assertThat(diagnostic.get("location")).isEqualTo(Map.of("region",
                Map.of("startLine", 2, "startColumn", 5, "endLine", 2, "endColumn", 6)));
        assertThat(errors(Map.of("format", 1, "producer", "cli", "diagnostics", List.of(diagnostic)))).isEmpty();
    }

    @Test
    void aCodeNamesItsOwner() {
        DiagnosticReport.Diagnostic diagnostic = new DiagnosticReport.Diagnostic("my.tool-x/SOME_CODE_2",
                DiagnosticReport.Severity.INFORMATION, "m", null, Map.of(), List.of());

        assertThat(diagnostic.owner()).isEqualTo("my.tool-x");
        for (String code : List.of("STEP_AMBIGUOUS", "Gherkin/STEP", "gherkin/step", "gherkin/", "/STEP")) {
            assertThatThrownBy(() -> new DiagnosticReport.Diagnostic(code, DiagnosticReport.Severity.ERROR, "m",
                    null, Map.of(), List.of())).as(code).isInstanceOf(IllegalArgumentException.class);
            assertThat(errors(Map.of("format", 1, "producer", "p", "diagnostics",
                    List.of(Map.of("code", code, "severity", "ERROR", "message", "m"))))).as(code).isNotEmpty();
        }
    }

    @Test
    void aRegionCountsFromOneAndEndsAfterItStarts() {
        assertThatThrownBy(() -> new DiagnosticReport.Region(0, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiagnosticReport.Region(2, 1, 1, 9)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiagnosticReport.Region(2, 5, 2, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiagnosticReport.Location("a b.feature", new DiagnosticReport.Region(1, 1, 1, 1)))
                .as("a URI reference escapes its spaces").isInstanceOf(IllegalArgumentException.class);
    }
}
