package io.pickleflow.processor;

import io.pickleflow.interchange.catalog.CodeCatalogs;
import io.pickleflow.interchange.diagnostic.DiagnosticReports;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The report of what a compilation finds wrong, as tools in any language read it. */
class ProblemReportTest {

    @TempDir
    Path directory;

    @Test
    void aGlueProblemIsReportedWithItsCodeAtTheJavaSource() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        public class Steps {
                            @Given("the shopper pays {int}")
                            public void pay() {}
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        Path report = compilation.classes().resolve(ProblemReport.DIAGNOSTICS);
        assertThat(PublishedSchemas.errors(DiagnosticReports.class, DiagnosticReports.SCHEMA, report)).isEmpty();
        JsonObject diagnostic = diagnostics(report).getJsonObject(0);
        assertThat(diagnostic.getString("code")).isEqualTo("jvm/STEP_PARAMETER_COUNT");
        assertThat(diagnostic.getString("severity")).isEqualTo("ERROR");
        JsonObject location = diagnostic.getJsonObject("location");
        // relative to the report, so it names the source wherever the build is
        assertThat(Path.of(report.getParent().toUri().resolve(location.getString("uri"))))
                .isEqualTo(directory.resolve("src/shop/Steps.java"));
        assertThat(location.getJsonObject("region").getInt("startLine")).isEqualTo(6);
        assertExplained(report);
    }

    @Test
    void featureProblemsKeepGherkinCodesAndNameTheirDefinitions() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.WebSteps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        @Where("@web")
                        public class WebSteps {
                            @Given("the shopper pays")
                            public void pay() {}
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          Scenario: Through the API
                            Given the shopper pays
                            And nothing else
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        Path report = compilation.classes().resolve(ProblemReport.DIAGNOSTICS);
        assertThat(PublishedSchemas.errors(DiagnosticReports.class, DiagnosticReports.SCHEMA, report)).isEmpty();
        JsonObject read = read(report);
        // found with the vocabulary written beside it, which says when it is stale
        String vocabulary = Files.readString(report.resolveSibling("vocabulary.json"), StandardCharsets.UTF_8);
        assertThat(vocabulary).contains(read.getString("fingerprint"));
        List<JsonObject> diagnostics = diagnostics(report).getValuesAs(JsonObject.class);
        assertThat(diagnostics).extracting(diagnostic -> diagnostic.getString("code"))
                .containsExactly("gherkin/STEP_FILTERED_OUT", "gherkin/STEP_UNIMPLEMENTED");

        JsonObject filtered = diagnostics.get(0);
        assertThat(Path.of(report.getParent().toUri().resolve(filtered.getJsonObject("location").getString("uri"))))
                .isEqualTo(compilation.classes().resolve("features/pay.feature"));
        assertThat(filtered.getJsonObject("arguments").getJsonArray("filters").getString(0)).isEqualTo("(@web)");
        JsonObject definition = filtered.getJsonArray("related").getJsonObject(0).getJsonObject("location");
        assertThat(Path.of(report.getParent().toUri().resolve(definition.getString("uri"))))
                .isEqualTo(directory.resolve("src/shop/WebSteps.java"));
        assertThat(definition.getJsonObject("region").getInt("startLine")).isEqualTo(7);
        assertExplained(report);
    }

    @Test
    void aCleanCompilationReplacesTheReportOfTheOneBefore() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", """
                        package shop;

                        import io.pickleflow.glue.annotation.api.*;

                        public class Steps {
                            @Given("the shopper pays")
                            public void pay() {}
                        }
                        """)
                .feature("features/pay.feature", """
                        Feature: Paying
                          Scenario: Paying
                            Given the shopper pays
                        """)
                .compile();

        assertThat(compilation.success()).isTrue();
        assertThat(diagnostics(compilation.classes().resolve(ProblemReport.DIAGNOSTICS))).isEmpty();
    }

    /** Every code in the report is in a catalog written beside it, with the arguments its diagnostic carries. */
    private static void assertExplained(Path report) throws IOException {
        Path catalogs = report.resolveSibling("catalogs");
        for (JsonObject diagnostic : diagnostics(report).getValuesAs(JsonObject.class)) {
            String[] code = diagnostic.getString("code").split("/", 2);
            Path catalog = catalogs.resolve(code[0] + ".json");
            assertThat(PublishedSchemas.errors(CodeCatalogs.class, CodeCatalogs.SCHEMA, catalog)).isEmpty();
            JsonObject entry = read(catalog).getJsonArray("codes").getValuesAs(JsonObject.class).stream()
                    .filter(candidate -> candidate.getString("name").equals(code[1])).findFirst().orElseThrow();
            List<String> declared = entry.containsKey("arguments")
                    ? entry.getJsonArray("arguments").getValuesAs(JsonObject.class).stream()
                    .map(argument -> argument.getString("name")).toList()
                    : List.of();
            if (diagnostic.containsKey("arguments")) {
                assertThat(declared).containsAll(diagnostic.getJsonObject("arguments").keySet());
            }
        }
    }

    private static JsonObject read(Path report) throws IOException {
        try (JsonReader reader = Json.createReader(new StringReader(Files.readString(report)))) {
            return reader.readObject();
        }
    }

    private static JsonArray diagnostics(Path report) throws IOException {
        return read(report).getJsonArray("diagnostics");
    }
}
