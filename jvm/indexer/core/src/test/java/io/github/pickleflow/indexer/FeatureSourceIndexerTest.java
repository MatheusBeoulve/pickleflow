package io.github.pickleflow.indexer;

import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.indexer.api.FeatureSource;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureSourceIndexerTest {

    /** Test {@link FeatureSource} registered via {@code META-INF/services/io.github.pickleflow.indexer.api.FeatureSource}. */
    public static final class StubFeatureSource implements FeatureSource {
        @Override
        public boolean accepts(URI uri) {
            return "stub".equals(uri.getScheme());
        }

        @Override
        public List<Feature> features(URI uri) {
            if ("stub:large".equals(uri.toString())) {
                return List.of(largeFeature(uri));
            }
            if ("stub:bad-tag".equals(uri.toString())) {
                return List.of(Feature.builder()
                        .name("Missing required tag")
                        .sourceUri(uri)
                        .addScenario(Scenario.builder()
                                .name("No owner")
                                .addStep(StepNode.given("stub step runs"))
                                .build())
                        .build());
            }
            return List.of(Feature.builder()
                    .name("Stub feature")
                    .sourceUri(uri)
                    .addTag(Tag.of("Owner"))
                    .addScenario(Scenario.builder()
                            .name("Runs from FeatureSource")
                            .addStep(StepNode.given("stub step runs"))
                            .build())
                    .build());
        }
    }

    /** Scenarios in {@link #largeFeature}: far more code than one JVM method holds. */
    static final int LARGE_SCENARIOS = 3_000;
    /** Chars of its DocString: more than one class file constant holds. */
    static final int LARGE_DOC_STRING = 200_000;

    /** A feature as large as one a test management tool exports for a whole product. */
    static Feature largeFeature(URI uri) {
        Feature.Builder feature = Feature.builder()
                .name("Every regression check")
                .sourceUri(uri)
                .addTag(Tag.of("Owner"));
        feature.addScenario(Scenario.builder()
                .name("Imports the full catalog export")
                .addStep(StepNode.builder()
                        .keyword(StepKeyword.GIVEN)
                        .text("the catalog export:")
                        .docString(DocString.of("csv", "isbn,title\n" + "9780441013593,Dune\n".repeat(
                                LARGE_DOC_STRING / "9780441013593,Dune\n".length())))
                        .build())
                .build());
        for (int i = 1; i <= LARGE_SCENARIOS; i++) {
            feature.addScenario(Scenario.builder()
                    .name("Regression check " + i)
                    .addStep(StepNode.given("stub step runs"))
                    .addStep(StepNode.then("check " + i + " passes"))
                    .build());
        }
        return feature.build();
    }

    @TempDir
    Path dir;

    @Test
    void loadsAndRunsFeaturesFromFeatureSourceSpi() throws Exception {
        IndexerTestHarness harness = new IndexerTestHarness(dir.resolve("ok"))
                .source("stub.Owner", """
                        package stub;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        @Meta(targets = {MetaTarget.FEATURE}, required = {MetaTarget.FEATURE})
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {}
                        """)
                .source("stub.StubSteps", """
                        package stub;

                        import io.github.pickleflow.glue.annotation.api.Given;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        public class StubSteps {
                            @Given("stub step runs")
                            public void run() {
                                IndexerCalls.add("stub:ok");
                            }
                        }
                        """);
        harness.build();

        List<Path> cp = classpathEntries();
        Path out = dir.resolve("ok-out");
        PickleFlowIndexer.Result result = PickleFlowIndexer.run(new PickleFlowIndexer.Options(
                "stub-ok", List.of(harness.classesDir()), out, cp, List.of(), List.of(), true,
                List.of(), List.of("stub:features/ok.feature")));
        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();
        assertThat(Files.isRegularFile(out.resolve(PickleFlowIndexer.SERVICES))).isTrue();

        Path badOut = dir.resolve("bad-out");
        PickleFlowIndexer.Result bad = PickleFlowIndexer.run(new PickleFlowIndexer.Options(
                "stub-bad", List.of(harness.classesDir()), badOut, cp, List.of(), List.of(), true,
                List.of(), List.of("stub:bad-tag")));
        assertThat(bad.success()).isFalse();
        assertThat(bad.errors()).anyMatch(msg -> msg.contains("Owner"));
    }

    @Test
    void generatesAndRunsFeaturesTooLargeForOneMethodOrConstant() throws Exception {
        IndexerTestHarness harness = new IndexerTestHarness(dir.resolve("large"))
                .source("stub.Owner", """
                        package stub;

                        import io.github.pickleflow.gherkin.annotation.api.Meta;
                        import io.github.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        @Meta(targets = {MetaTarget.FEATURE})
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {}
                        """)
                .source("stub.RegressionSteps", """
                        package stub;

                        import io.github.pickleflow.gherkin.model.DocString;
                        import io.github.pickleflow.glue.annotation.api.Given;
                        import io.github.pickleflow.glue.annotation.api.Then;
                        import io.github.pickleflow.indexer.IndexerCalls;

                        public class RegressionSteps {

                            @Given("stub step runs")
                            public void runs() {
                            }

                            @Given("the catalog export:")
                            public void export(DocString export) {
                                IndexerCalls.add("export of " + export.content().length() + " chars");
                            }

                            @Then("check {int} passes")
                            public void check(int number) {
                                IndexerCalls.add("check");
                            }
                        }
                        """);
        harness.compile();
        Path out = dir.resolve("large-out");

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(new PickleFlowIndexer.Options(
                "large", List.of(harness.classesDir()), out, classpathEntries(), List.of(), List.of(), true,
                List.of(), List.of("stub:large")));

        assertThat(result.errors()).isEmpty();
        assertThat(result.specificationClass()).isNotNull();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{out.toUri().toURL(),
                harness.classesDir().toUri().toURL()}, FeatureSourceIndexerTest.class.getClassLoader())) {
            assertThat(IndexerTestHarness.run(loader, new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        }
        List<String> calls = IndexerCalls.take();
        assertThat(calls).hasSize(LARGE_SCENARIOS + 1);
        int exported = "isbn,title\n".length() + "9780441013593,Dune\n".length()
                * (LARGE_DOC_STRING / "9780441013593,Dune\n".length());
        assertThat(calls).contains("export of " + exported + " chars");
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
