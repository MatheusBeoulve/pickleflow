package io.github.pickleflow.indexer;

import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies JSON interchange schema conformance, ASM {@code SourceFile}/{@code LineNumberTable} position fidelity,
 * and deterministic output across repeated runs of {@link PickleFlowIndexer}.
 */
class IndexerSchemaAndDeterminismTest {

    @TempDir
    Path dir;

    @Test
    void emittedJsonConformsToPublishedSchemasAndIncludesBytecodeSourceLocations() throws Exception {
        IndexerTestHarness harness = richHarness(dir.resolve("schema"));
        PickleFlowIndexer.Result result = harness.build();
        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();

        Path out = harness.outputDir();
        Path vocabFile = out.resolve(PickleFlowIndexer.VOCABULARY);
        Path bindingsFile = out.resolve(PickleFlowIndexer.BINDINGS);
        Path diagnosticsFile = out.resolve(PickleFlowIndexer.DIAGNOSTICS);
        Path jvmCatalog = out.resolve(PickleFlowIndexer.CATALOGS + "jvm.json");
        Path gherkinCatalog = out.resolve(PickleFlowIndexer.CATALOGS + "gherkin.json");

        assertThat(PublishedSchemas.errors(Vocabularies.class, "vocabulary.schema.json", vocabFile)).isEmpty();
        assertThat(PublishedSchemas.errors(Bindings.class, Bindings.SCHEMA, bindingsFile)).isEmpty();
        assertThat(PublishedSchemas.errors(DiagnosticReports.class, DiagnosticReports.SCHEMA, diagnosticsFile)).isEmpty();
        assertThat(PublishedSchemas.errors(CodeCatalogs.class, CodeCatalogs.SCHEMA, jvmCatalog)).isEmpty();
        assertThat(PublishedSchemas.errors(CodeCatalogs.class, CodeCatalogs.SCHEMA, gherkinCatalog)).isEmpty();

        JsonObject vocab = readJson(vocabFile);
        JsonArray stepTypes = vocab.getJsonArray("stepTypes");
        assertThat(stepTypes).isNotEmpty();
        for (JsonValue value : stepTypes) {
            JsonObject source = value.asJsonObject().getJsonObject("source");
            assertThat(source).as("stepType source").isNotNull();
            assertThat(source.getString("uri")).endsWith("RichSteps.java");
            assertThat(source.getInt("line")).isGreaterThan(0);
            assertThat(source.getString("symbol")).startsWith("RichSteps.");
        }

        JsonArray paramTypes = vocab.getJsonArray("parameterTypes");
        boolean foundCustomPt = false;
        for (JsonValue value : paramTypes) {
            JsonObject pt = value.asJsonObject();
            if (pt.getString("placeholder").equals("{sku}")) {
                foundCustomPt = true;
                JsonObject source = pt.getJsonObject("source");
                assertThat(source).isNotNull();
                assertThat(source.getString("uri")).endsWith("RichSteps.java");
                assertThat(source.getInt("line")).isGreaterThan(0);
            }
        }
        assertThat(foundCustomPt).isTrue();

        JsonObject bindings = readJson(bindingsFile);
        JsonArray items = bindings.getJsonArray("bindings");
        assertThat(items).isNotEmpty();
        for (JsonValue value : items) {
            JsonObject source = value.asJsonObject().getJsonObject("source");
            assertThat(source).as("binding source").isNotNull();
            assertThat(source.getString("uri")).endsWith(".java");
            assertThat(source.getInt("line")).isGreaterThan(0);
        }
    }

    @Test
    void glueDiagnosticsCarryBytecodeSourceLocationsAndConformToSchema() throws Exception {
        IndexerTestHarness harness = new IndexerTestHarness(dir.resolve("diag"))
                .source("bad.BadGlue", """
                        package bad;

                        import io.github.pickleflow.glue.annotation.api.Given;

                        public class BadGlue {
                            @Given("private step")
                            private void nope() {}

                            @Given("mismatch {int}")
                            public void wrongArity() {}
                        }
                        """);

        PickleFlowIndexer.Result result = harness.build();
        assertThat(result.success()).isFalse();
        assertThat(result.errors()).isNotEmpty();

        Path diagnosticsFile = harness.outputDir().resolve(PickleFlowIndexer.DIAGNOSTICS);
        assertThat(PublishedSchemas.errors(DiagnosticReports.class, DiagnosticReports.SCHEMA, diagnosticsFile)).isEmpty();

        JsonObject report = readJson(diagnosticsFile);
        JsonArray diags = report.getJsonArray("diagnostics");
        assertThat(diags).hasSizeGreaterThanOrEqualTo(2);
        for (JsonValue value : diags) {
            JsonObject location = value.asJsonObject().getJsonObject("location");
            assertThat(location).as("glue diagnostic location").isNotNull();
            assertThat(location.getString("uri")).isEqualTo("bad/BadGlue.java");
            assertThat(location.getJsonObject("region").getInt("startLine")).isGreaterThan(0);
        }
    }

    @Test
    void repeatedIndexingProducesDeterministicArtifacts() throws Exception {
        IndexerTestHarness harness = richHarness(dir.resolve("det"));
        PickleFlowIndexer.Result first = harness.build();
        assertThat(first.success()).isTrue();

        Map<String, byte[]> snapshot1 = snapshotFiles(harness.outputDir());
        String vocab1 = normalizedVocabulary(harness.outputDir().resolve(PickleFlowIndexer.VOCABULARY));
        String fingerprint1 = readJson(harness.outputDir().resolve(PickleFlowIndexer.VOCABULARY))
                .getJsonObject("origin").getString("fingerprint");

        List<Path> classpath = classpathEntries();
        Path out2 = dir.resolve("det-out2");
        PickleFlowIndexer.Result second = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                "det",
                List.of(harness.classesDir()),
                out2,
                classpath,
                List.of(dir.resolve("det/features"))));
        assertThat(second.success()).isTrue();
        assertThat(second.specificationClass()).isEqualTo(first.specificationClass());

        Map<String, byte[]> snapshot2 = snapshotFiles(out2);
        String vocab2 = normalizedVocabulary(out2.resolve(PickleFlowIndexer.VOCABULARY));
        String fingerprint2 = readJson(out2.resolve(PickleFlowIndexer.VOCABULARY))
                .getJsonObject("origin").getString("fingerprint");

        assertThat(fingerprint2).isEqualTo(fingerprint1);
        assertThat(vocab2).isEqualTo(vocab1);
        assertThat(snapshot2.keySet()).isEqualTo(snapshot1.keySet());
        for (String rel : snapshot1.keySet()) {
            if (rel.equals(PickleFlowIndexer.VOCABULARY)) {
                continue;
            }
            assertThat(snapshot2.get(rel))
                    .as("deterministic output for %s", rel)
                    .isEqualTo(snapshot1.get(rel));
        }
    }

    private static IndexerTestHarness richHarness(Path root) {
        return new IndexerTestHarness(root)
                .source("rich.RetryTag", """
                        package rich;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.github.pickleflow.glue.annotation.api.PolicyBy;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        @Meta(targets = {MetaTarget.SCENARIO})
                        @PolicyBy(RetryTagPolicy.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface RetryTag {
                            int max() default 2;
                        }
                        """)
                .source("rich.RetryTagPolicy", """
                        package rich;

                        import io.github.pickleflow.platform.api.Execution;
                        import io.github.pickleflow.platform.api.Middleware;

                        public class RetryTagPolicy implements Middleware {
                            public RetryTagPolicy(RetryTag tag) {}

                            @Override
                            public void execute(Execution execution) throws Throwable {
                                execution.proceed();
                            }
                        }
                        """)
                .source("rich.RichSteps", """
                        package rich;

                        import io.github.pickleflow.glue.annotation.api.Around;
                        import io.github.pickleflow.glue.annotation.api.Given;
                        import io.github.pickleflow.glue.annotation.api.Observer;
                        import io.github.pickleflow.glue.annotation.api.ParameterType;
                        import io.github.pickleflow.glue.annotation.api.Then;
                        import io.github.pickleflow.glue.annotation.api.Where;
                        import io.github.pickleflow.platform.api.Completed;
                        import io.github.pickleflow.platform.api.Execution;

                        public class RichSteps {
                            public record Sku(String code) {}

                            @ParameterType(value = "{sku}", regexps = "SKU-([A-Z0-9]+)", valueGroup = 1)
                            public Sku sku(String code) {
                                return new Sku(code);
                            }

                            @Around(scope = "scenario", order = 1)
                            @Where("@rich")
                            public void around(Execution execution) throws Throwable {
                                execution.proceed();
                            }

                            @Observer(order = 1)
                            public void observe(Completed event) {}

                            @Given("rich catalog has {sku}")
                            public void catalog(Sku sku) {}

                            @Then("rich order succeeds")
                            public void ok() {}
                        }
                        """)
                .feature("rich/rich.feature", """
                        # extended: true
                        Feature: Rich schema check
                          @rich
                          @RetryTag(max = 2)
                          Scenario: Schema and source locations
                            Given rich catalog has SKU-A1
                            Then rich order succeeds
                        """);
    }

    private static JsonObject readJson(Path file) throws IOException {
        try (JsonReader reader = Json.createReader(new StringReader(Files.readString(file, StandardCharsets.UTF_8)))) {
            return reader.readObject();
        }
    }

    private static String normalizedVocabulary(Path file) throws IOException {
        JsonObject root = readJson(file);
        var copy = Json.createObjectBuilder(root);
        JsonObject origin = root.getJsonObject("origin");
        if (origin != null) {
            var originCopy = Json.createObjectBuilder(origin);
            originCopy.remove("exportedAt");
            // named from where the vocabulary is written: the same directories, resolved
            var roots = Json.createArrayBuilder();
            for (JsonValue featureRoot : origin.getJsonArray("featureRoots")) {
                roots.add(Path.of(file.toUri().resolve(((JsonString) featureRoot).getString())).normalize().toString());
            }
            originCopy.add("featureRoots", roots);
            copy.add("origin", originCopy.build());
        }
        return copy.build().toString();
    }

    private static Map<String, byte[]> snapshotFiles(Path root) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.filter(Files::isRegularFile).sorted().toList()) {
                files.put(root.relativize(path).toString().replace('\\', '/'), Files.readAllBytes(path));
            }
        }
        return files;
    }

    private static List<Path> classpathEntries() {
        List<Path> paths = new ArrayList<>();
        String cp = System.getProperty("java.class.path");
        int start = 0;
        while (start <= cp.length()) {
            int next = cp.indexOf(File.pathSeparatorChar, start);
            String entry = next < 0 ? cp.substring(start) : cp.substring(start, next);
            if (!entry.isBlank()) {
                paths.add(Path.of(entry));
            }
            if (next < 0) {
                break;
            }
            start = next + 1;
        }
        return paths;
    }
}
