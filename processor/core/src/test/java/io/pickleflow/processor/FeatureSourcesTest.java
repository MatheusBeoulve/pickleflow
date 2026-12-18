package io.pickleflow.processor;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Features a {@code FeatureSource} reads: checked on their model, as files are on their text; and locations that
 * cannot be read failing the compilation, not the compiler.
 */
class FeatureSourcesTest {

    private static final String GLUE = """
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

    private static final String SMOKE = """
            package shop;

            import io.pickleflow.gherkin.model.tag.Meta;
            import java.lang.annotation.*;

            @Meta
            @Retention(RetentionPolicy.RUNTIME)
            public @interface Smoke {
                int level();
            }
            """;

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    @Test
    void featuresFromASourceRunAndWarnOfTheStepsNoDefinitionMatches() {
        TestFeatureSource.put("features/shop", """
                # extended: true
                Feature: Shop
                  @Smoke(level = 1)
                  Scenario: Buy
                    Given a step
                    And an unknown step
                """);
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:features/shop")
                .source("shop.Steps", GLUE)
                .source("shop.Smoke", SMOKE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/shop:6", "No step definition matches 'an unknown step'");
        assertThat(compilation.specification()).startsWith(SpecificationWriter.PACKAGE + ".");
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).as("its unknown step is pending")
                .isEqualTo(Status.PENDING);
        assertThat(Calls.take()).containsExactly("step");
    }

    @Test
    void stepsFromASourceMatchingOnlyADefinitionForAnotherKeywordWarnAndRunWithIt() {
        TestFeatureSource.put("features/shop", """
                Feature: Shop
                  Scenario: Buy
                    When a step
                """);
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:features/shop")
                .source("shop.Steps", GLUE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.messages(Diagnostic.Kind.WARNING)).singleElement().asString()
                .contains("features/shop:3", "Step 'a step' is for Given steps, but is used as a When step; it runs "
                        + "with it");
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step");
    }

    @Test
    void theTagsOfFeaturesFromASourceAreChecked() {
        TestFeatureSource.put("features/tags", """
                # extended: true
                Feature: Tags
                  @Smoke(level = 1, speed = 2)
                  Scenario: Buy
                    Given a step

                  @Smoke(level = "high")
                  Scenario: Sell
                    Given a step
                """);
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:features/tags")
                .source("shop.Steps", GLUE)
                .source("shop.Smoke", SMOKE)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).satisfiesExactly(
                first -> assertThat(first).startsWith("PickleFlow: features/tags:3:")
                        .contains("@Smoke", "speed", "[gherkin/META_TAG_UNKNOWN_ATTRIBUTE]"),
                second -> assertThat(second).startsWith("PickleFlow: features/tags:7:")
                        .contains("@Smoke", "[gherkin/META_TAG_INVALID]"));
        assertThat(compilation.generated()).noneMatch(name -> name.startsWith(SpecificationWriter.PACKAGE + "."));
    }

    @Test
    void aFailingSourceFailsTheCompilationWithWhatHappened() {
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:broken")
                .source("shop.Steps", GLUE)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .startsWith("PickleFlow: io.pickleflow.processor.TestFeatureSource failed to read test:broken: ")
                .contains("the source is down");
    }

    @Test
    void aLocationThatIsNoURIOrPathIsAnError() {
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=file:/a b%")
                .source("shop.Steps", GLUE)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .startsWith("PickleFlow: cannot read the location file:/a b%: ");
    }

    @Test
    void featuresWithoutLineNumbersGetUniqueNodeIdsAtRuntime() {
        StepNode step = new StepNode(StepKeyword.GIVEN, "a step", null, null);
        Scenario first = new Scenario("First", "", List.of(), List.of(step), List.of());
        Scenario second = new Scenario("Second", "", List.of(), List.of(step), List.of());
        Feature feature = new Feature("en", "No lines", "", List.of(), null, List.of(first, second), List.of(),
                List.of(), null);
        TestFeatureSource.putFeatures("features/noline", List.of(feature));

        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:features/noline")
                .source("shop.Steps", GLUE)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(compilation.run(Map.of(), new ArrayList<>()).status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("step", "step");
    }

    @Test
    void featuresFromASourceMissingRequiredMetaTagFailCompilation() {
        TestFeatureSource.put("features/required", """
                Feature: Missing Owner
                  Scenario: Buy
                    Given a step
                """);
        Compilation compilation = new Compilation(directory)
                .option("-Apickleflow.features=test:features/required")
                .source("shop.Steps", GLUE)
                .source("shop.Owner", """
                        package shop;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import java.lang.annotation.*;

                        @Meta(required = MetaTarget.FEATURE)
                        @Retention(RetentionPolicy.RUNTIME)
                        public @interface Owner {
                        }
                        """)
                .compile();

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).singleElement().asString()
                .startsWith("PickleFlow: features/required:1:")
                .contains("@Owner", "[gherkin/META_TAG_MISSING]");
        assertThat(compilation.generated()).noneMatch(name -> name.startsWith(SpecificationWriter.PACKAGE + "."));
    }
}
