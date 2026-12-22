package io.pickleflow.indexer;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.indexer.api.FeatureSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureSourceIndexerTest {

    /** Test {@link FeatureSource} registered via {@code META-INF/services/io.pickleflow.indexer.api.FeatureSource}. */
    public static final class StubFeatureSource implements FeatureSource {
        @Override
        public boolean accepts(URI uri) {
            return "stub".equals(uri.getScheme());
        }

        @Override
        public List<Feature> features(URI uri) {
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

    @TempDir
    Path dir;

    @Test
    void loadsAndRunsFeaturesFromFeatureSourceSpi() throws Exception {
        IndexerTestHarness harness = new IndexerTestHarness(dir.resolve("ok"))
                .source("stub.Owner", """
                        package stub;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;

                        @Meta(targets = {MetaTarget.FEATURE}, required = {MetaTarget.FEATURE})
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {}
                        """)
                .source("stub.StubSteps", """
                        package stub;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.indexer.IndexerCalls;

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
