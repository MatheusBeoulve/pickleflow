package io.pickleflow.processor;

import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the processor fits the build tools: features edited without recompiling, Gradle's and IntelliJ's layouts, and
 * indexes of many glue classes.
 */
class BuildToolsTest {

    private static final String STEPS = """
            package shop;

            import io.pickleflow.glue.annotation.api.*;
            import io.pickleflow.processor.Calls;

            class Steps {
                @Given("a step")
                void step() {
                    Calls.add("step");
                }
            }
            """;

    private static final String FEATURE = """
            Feature: Shop
              Scenario: Buy
                Given a step
            """;

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    @Test
    void aFeatureEditedSinceCompilingRunsAsItIsNow() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);

        // a build tool copying the edited resource, but not compiling again
        Files.writeString(compilation.classes().resolve("features/shop.feature"),
                FEATURE + "\n  Scenario: Sell\n    Given a step\n", StandardCharsets.UTF_8);

        Calls.take();

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).as("both scenarios, the one added since compiling too").containsExactly("step", "step");
    }

    @Test
    void aFeatureAnotherClassPathEntryAlsoHoldsIsCheckedAgainstItsOwnCopy() throws IOException {
        Path other = directory.resolve("other");
        Files.createDirectories(other.resolve("features"));
        Files.writeString(other.resolve("features/shop.feature"), "Feature: Someone else's\n", StandardCharsets.UTF_8);
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .aheadOnClassPath(other)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step");
    }

    @Test
    void aFeatureDeletedSinceCompilingNoLongerRuns() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();

        Files.delete(compilation.classes().resolve("features/shop.feature"));

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).isEmpty();
    }

    @Test
    void renamingTheSoleFeatureWithoutRecompilingStillRunsIt() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();

        Files.delete(compilation.classes().resolve("features/shop.feature"));
        Files.writeString(compilation.classes().resolve("features/checkout.feature"),
                FEATURE.replace("Shop", "Checkout"), StandardCharsets.UTF_8);

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step");
    }

    @Test
    void recompilingAfterRenamingAFeatureKeepsTheSameSpecificationClassName() throws IOException {
        Compilation first = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();
        String firstSpec = first.specification();

        Files.delete(first.classes().resolve("features/shop.feature"));
        Compilation second = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/checkout.feature", FEATURE)
                .compile();

        assertThat(second.specification()).isEqualTo(firstSpec);
    }

    @Test
    void editingAFeatureToDropARequiredMetaTagFailsAtRuntimeToo() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Owner", """
                        package shop;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.*;

                        @Meta(targets = MetaTarget.FEATURE, required = MetaTarget.FEATURE)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {
                        }
                        """)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", """
                        @Owner
                        Feature: Shop
                          Scenario: Buy
                            Given a step
                        """)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();

        Files.writeString(compilation.classes().resolve("features/shop.feature"), FEATURE, StandardCharsets.UTF_8);

        var result = compilation.run(Map.of(), new ArrayList<>());
        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasStackTraceContaining("@Owner").hasStackTraceContaining("[gherkin/META_TAG_MISSING]");
    }

    @Test
    void underGradleTheFeaturesAreReadFromTheSourceSetsResources() {
        Compilation compilation = new Compilation(directory.resolve("shop"))
                .classesAt("build/classes/java/test")
                .source("shop.Steps", STEPS)
                .file("src/test/resources/features/shop.feature", FEATURE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generatedSource(compilation.specification()))
                .contains("new FeatureLocation.Classpath(\"\", List.of(\"features/shop.feature\"))");
        assertThat(FeatureFiles.gradleResources(Path.of("/work/shop/build/classes/kotlin/main")))
                .isEqualTo(Path.of("/work/shop/src/main/resources"));
        assertThat(FeatureFiles.gradleResources(Path.of("/work/shop/target/test-classes"))).isNull();
    }

    @Test
    void underGradleExplicitClasspathOptionReadsFromSourceSetsResources() {
        Compilation compilation = new Compilation(directory.resolve("shop"))
                .classesAt("build/classes/java/test")
                .option("-Apickleflow.features=classpath:features")
                .source("shop.Steps", STEPS)
                .file("src/test/resources/features/shop.feature", FEATURE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generatedSource(compilation.specification()))
                .contains("new FeatureLocation.Classpath(\"features\", List.of(\"features/shop.feature\"))");
    }

    @Test
    void underIntelliJTheMainAndTestOutputsOfAModuleAreOneProject() {
        assertThat(Index.project(null, Path.of("/work/shop/out/production/shop-core")))
                .isEqualTo(Index.project(null, Path.of("/work/shop/out/test/shop-core")))
                .isEqualTo(Path.of("/work/shop/out/shop-core").toString());
        assertThat(Index.project(null, Path.of("/work/shop/out/production/shop-web")))
                .isNotEqualTo(Index.project(null, Path.of("/work/shop/out/production/shop-core")));
    }

    @Test
    void anIndexOfManyGlueClassesSplitsItsListsAndIsReadWhole() {
        Compilation library = new Compilation(directory.resolve("library"));
        int classes = 1100;
        String packageName = "com.example.a.rather.long_package_name.to.fill.the.index.quickly";
        for (int i = 0; i < classes; i++) {
            library.source(packageName + ".Steps" + i, """
                    package %s;

                    import io.pickleflow.glue.annotation.api.*;
                    import io.pickleflow.processor.Calls;

                    @Glue(visibility = Glue.Visibility.LIBRARY)
                    public class Steps%d {
                        @Given("step %d")
                        void step() {
                            Calls.add("step %d");
                        }
                    }
                    """.formatted(packageName, i, i, i));
        }
        library.compile();
        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        String index = library.generatedSource(library.generatedWithIndex().stream()
                .filter(name -> name.startsWith(Index.PACKAGE + "."))
                .findFirst()
                .orElseThrow());
        assertThat(index).contains("GLUE_0", "GLUE_1");

        Compilation application = new Compilation(directory.resolve("application"))
                .dependsOn(library)
                .source("shop.Nothing", "package shop; class Nothing {}")
                .feature("features/all.feature", "Feature: All\n  Scenario: Every step\n"
                        + IntStream.of(0, classes / 2, classes - 1)
                        .mapToObj(i -> "    Given step " + i + "\n")
                        .collect(Collectors.joining()))
                .compile();

        assertThat(application.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(application.messages(Diagnostic.Kind.WARNING)).isEmpty();
        assertThat(application.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step 0", "step 550", "step 1099");
    }

    @Test
    void declaresGradleIncrementalAggregatingProcessor() throws IOException {
        try (InputStream stream = PickleFlowProcessor.class.getClassLoader()
                .getResourceAsStream("META-INF/gradle/incremental.annotation.processors")) {
            assertThat(stream).isNotNull();
            String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(content.lines()).containsExactly(
                    PickleFlowProcessor.class.getName() + ",aggregating");
        }
    }
}
