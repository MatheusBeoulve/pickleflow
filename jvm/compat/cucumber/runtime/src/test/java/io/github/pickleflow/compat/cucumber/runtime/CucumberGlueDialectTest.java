package io.github.pickleflow.compat.cucumber.runtime;

import io.github.pickleflow.compat.cucumber.glue.CucumberGlueDialect;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.indexer.PickleFlowIndexer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link CucumberGlueDialect} works via {@link ServiceLoader} inside {@link PickleFlowIndexer} without
 * {@code javac} annotation processing.
 */
class CucumberGlueDialectTest {

    @TempDir
    Path dir;

    @Test
    void indexesCucumberAnnotationsThroughTheGlueDialectService() throws Exception {
        assertThat(ServiceLoader.load(GlueDialect.class))
                .anyMatch(CucumberGlueDialect.class::isInstance);

        Path srcDir = dir.resolve("src");
        Path classesDir = dir.resolve("classes");
        Path outDir = dir.resolve("out");
        Path featDir = dir.resolve("features");
        Files.createDirectories(srcDir.resolve("cuke"));
        Files.createDirectories(classesDir);
        Files.createDirectories(featDir.resolve("cuke"));

        Path javaFile = srcDir.resolve("cuke/CukeSteps.java");
        Files.writeString(javaFile, """
                package cuke;

                import io.cucumber.datatable.DataTable;
                import io.cucumber.java.After;
                import io.cucumber.java.Before;
                import io.cucumber.java.DataTableType;
                import io.cucumber.java.ParameterType;
                import io.cucumber.java.Scenario;
                import io.cucumber.java.Transpose;
                import io.cucumber.java.en.Given;
                import io.cucumber.java.en.Then;
                import io.cucumber.java.en.When;
                import java.util.Map;

                public class CukeSteps {
                    public record Money(int cents) {}

                    public record Item(String sku) {}

                    @Before("@cuke")
                    public void setup(Scenario scenario) {}

                    @After("@cuke")
                    public void teardown(Scenario scenario) {}

                    @ParameterType("([0-9]+)c")
                    public Money money(String digits) {
                        return new Money(Integer.parseInt(digits));
                    }

                    @DataTableType
                    public Item item(Map<String, String> row) {
                        return new Item(row.get("sku"));
                    }

                    @Given("a Cucumber wallet with {money}")
                    public void wallet(Money money) {}

                    @When("items are scanned:")
                    public void scan(@Transpose DataTable table) {}

                    @Then("Cucumber completes cleanly")
                    public void done() {}
                }
                """, StandardCharsets.UTF_8);

        Files.writeString(featDir.resolve("cuke/cuke.feature"), """
                Feature: Cucumber SPI
                  @cuke
                  Scenario: Indexed via Jandex and ASM
                    Given a Cucumber wallet with 500c
                    When items are scanned:
                      | sku | A1 |
                    Then Cucumber completes cleanly
                """, StandardCharsets.UTF_8);

        String cp = System.getProperty("java.class.path");
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(collector, null, StandardCharsets.UTF_8)) {
            List<String> args = List.of("-proc:none", "-d", classesDir.toString(), "-classpath", cp,
                    "-encoding", "UTF-8", "-parameters");
            assertThat(javac.getTask(null, fm, collector, args, null,
                    fm.getJavaFileObjects(javaFile)).call()).isTrue();
        }

        List<Path> cpPaths = new ArrayList<>();
        int start = 0;
        while (start <= cp.length()) {
            int next = cp.indexOf(File.pathSeparatorChar, start);
            String entry = next < 0 ? cp.substring(start) : cp.substring(start, next);
            if (!entry.isBlank()) {
                cpPaths.add(Path.of(entry));
            }
            if (next < 0) {
                break;
            }
            start = next + 1;
        }

        PickleFlowIndexer.Result result = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                "cuke-test", List.of(classesDir), outDir, cpPaths, List.of(featDir)));
        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();
        assertThat(result.stats().steps()).isEqualTo(3);
        assertThat(result.stats().converters()).isEqualTo(2);
        String bindingsJson = Files.readString(outDir.resolve(PickleFlowIndexer.BINDINGS), StandardCharsets.UTF_8);
        assertThat(bindingsJson).contains("\"phase\": \"before\"").contains("\"phase\": \"after\"");
        assertThat(Files.isRegularFile(outDir.resolve("cuke/CukeSteps__PickleFlow.class"))).isTrue();
        assertThat(Files.isRegularFile(outDir.resolve(PickleFlowIndexer.JANDEX_INDEX))).isTrue();
        assertThat(Files.isRegularFile(outDir.resolve(PickleFlowIndexer.SERVICES))).isTrue();
    }
}
