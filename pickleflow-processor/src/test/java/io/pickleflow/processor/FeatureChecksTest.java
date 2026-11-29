package io.pickleflow.processor;

import io.pickleflow.processor.CompilationHarness.SourceFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureChecksTest {

    @TempDir
    Path tempDir;

    @Test
    void reportsFeatureProblemsAgainstThisCompilationsGlueAsWarnings() throws Exception {
        Path features = Files.createDirectories(tempDir.resolve("features"));
        Path checkout = Files.writeString(features.resolve("checkout.feature"), """
                # extended: true
                Feature: Checkout
                  @Retry(maxAttempts = "many")
                  Scenario: Pay
                    Given a cart worth 25 cents
                    When the shopper pays
                """);
        SourceFile retry = new SourceFile("com.check.Retry", """
                package com.check;

                import io.pickleflow.gherkin.model.tag.Meta;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Meta
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Retry {
                    int maxAttempts() default 1;
                }
                """);
        SourceFile glue = new SourceFile("com.check.CartSteps", """
                package com.check;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;

                @Glue
                public class CartSteps {
                    @Step("a cart worth {int} cents")
                    public void cart(int cents) {}
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir,
                List.of("-A" + FeatureChecks.OPTION + "=" + features), retry, glue)) {
            assertThat(result.success()).as("errors=%s", result.errorMessages()).isTrue();
            List<String> warnings = result.diagnostics().stream()
                    .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.WARNING)
                    .map(diagnostic -> diagnostic.getMessage(Locale.ROOT))
                    .filter(message -> message.startsWith(checkout.toString()))
                    .toList();

            assertThat(warnings)
                    .anyMatch(message -> message.startsWith(checkout + ":6:10: ")
                            && message.endsWith("[STEP_UNIMPLEMENTED]"))
                    .anyMatch(message -> message.contains("maxAttempts") && message.contains("[META_TAG_"))
                    .noneMatch(message -> message.contains("a cart worth 25 cents"));
        }
    }

    @Test
    void checksNothingWithoutTheOption() throws Exception {
        SourceFile glue = new SourceFile("com.quiet.Steps", """
                package com.quiet;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;

                @Glue
                public class Steps {
                    @Step("anything")
                    public void anything() {}
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, glue)) {
            assertThat(result.success()).isTrue();
            assertThat(result.diagnostics())
                    .noneMatch(diagnostic -> diagnostic.getMessage(Locale.ROOT).contains("PickleFlow"));
        }
    }
}
