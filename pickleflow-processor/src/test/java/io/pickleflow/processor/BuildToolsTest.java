package io.pickleflow.processor;

import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void aFeatureEditedSinceCompilingFailsTheRunInsteadOfRunningAsItWas() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);

        // a build tool copying the edited resource, but not compiling again
        Files.writeString(compilation.classes().resolve("features/shop.feature"),
                FEATURE + "\n  Scenario: Sell\n    Given a step\n", StandardCharsets.UTF_8);

        assertThatThrownBy(compilation::plan)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("classpath:features/shop.feature has changed since PickleFlow generated its specification "
                        + "from it: compile again, such as with a clean build, so that it runs as it is now");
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
    void aFeatureTheRunCannotReadIsNotChecked() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("shop.Steps", STEPS)
                .feature("features/shop.feature", FEATURE)
                .compile();

        Files.delete(compilation.classes().resolve("features/shop.feature"));

        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step");
    }

    @Test
    void underGradleTheFeaturesAreReadFromTheSourceSetsResources() {
        Compilation compilation = new Compilation(directory.resolve("shop"))
                .classesAt("build/classes/java/test")
                .source("shop.Steps", STEPS)
                .file("src/test/resources/features/shop.feature", FEATURE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.generated()).contains("features.ShopSpecification");
        assertThat(compilation.generatedSource("features.ShopSpecification"))
                .contains("URI.create(\"classpath:features/shop.feature\")");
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
        assertThat(compilation.generated()).contains("features.ShopSpecification");
        assertThat(compilation.generatedSource("features.ShopSpecification"))
                .contains("URI.create(\"classpath:features/shop.feature\")");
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
}
