package io.github.pickleflow.indexer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Standalone benchmark measuring baseline {@code javac -proc:none} and the Jandex + ASM {@link PickleFlowIndexer}
 * phase breakdown across project scales.
 */
class IndexerBenchmarkTest {

    record Case(String name, int packages, int classesPerPkg, int stepsPerClass, int convertersPerClass,
                int scenariosPerFeature, int nonGlueClasses) {}

    @TempDir
    Path root;

    @Test
    void reportsIndexerTimingsAndPhaseBreakdownAcrossScales() throws Exception {
        String cp = System.getProperty("java.class.path");
        List<Path> cpPaths = Arrays.stream(cp.split(File.pathSeparator))
                .filter(s -> !s.isBlank())
                .map(Path::of)
                .toList();

        List<Case> cases = List.of(
                new Case("small", 1, 5, 5, 1, 3, 0),
                new Case("medium", 5, 5, 10, 1, 4, 20),
                new Case("many-pkgs-20", 20, 2, 10, 1, 3, 20),
                new Case("monolith-400", 1, 1, 400, 10, 10, 0),
                new Case("large-conv400", 8, 5, 25, 10, 5, 80)
        );

        System.out.printf(Locale.ROOT, "%n%-16s %6s %6s %8s %9s %9s%n",
                "case", "steps", "convs", "javac_ms", "idx_ms", "total_ms");
        System.out.println("-".repeat(62));

        for (Case c : cases) {
            Path srcDir = root.resolve(c.name + "-src");
            Path featDir = root.resolve(c.name + "-feat");
            List<Path> sources = generateProject(c, srcDir, featDir);

            // Warmup
            Path wClasses = root.resolve(c.name + "-wi-cls");
            compile(cp, sources, wClasses, root.resolve(c.name + "-wi-gen"));
            PickleFlowIndexer.Result wr = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                    "bench", List.of(wClasses), root.resolve(c.name + "-wi-out"), cpPaths, List.of(featDir)));
            assertThat(wr.errors()).isEmpty();

            long[] javacTimes = new long[3];
            long[] idxTimes = new long[3];
            PickleFlowIndexer.Stats lastStats = null;
            for (int i = 0; i < 3; i++) {
                Path iCls = root.resolve(c.name + "-i" + i + "-cls");
                Path iOut = root.resolve(c.name + "-i" + i + "-out");
                javacTimes[i] = compile(cp, sources, iCls, root.resolve(c.name + "-i" + i + "-gen"));
                long t0 = System.nanoTime();
                PickleFlowIndexer.Result r = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                        "bench", List.of(iCls), iOut, cpPaths, List.of(featDir)));
                idxTimes[i] = System.nanoTime() - t0;
                assertThat(r.success()).isTrue();
                lastStats = r.stats();
            }
            Arrays.sort(javacTimes);
            Arrays.sort(idxTimes);
            double javacMs = javacTimes[1] / 1_000_000.0;
            double idxMs = idxTimes[1] / 1_000_000.0;
            int totalSteps = c.packages * c.classesPerPkg * c.stepsPerClass;
            int totalConvs = c.packages * c.classesPerPkg * c.convertersPerClass;
            System.out.printf(Locale.ROOT, "%-16s %6d %6d %8.1f %9.1f %9.1f%n",
                    c.name, totalSteps, totalConvs, javacMs, idxMs, javacMs + idxMs);
            if (c.name.equals("large-conv400") && lastStats != null) {
                System.out.printf(Locale.ROOT,
                        "  -> large-conv400 phases: index=%.1fms glue=%.1fms check=%.1fms "
                                + "asm=%.1fms json=%.1fms (emitted=%d classes)%n",
                        lastStats.indexNanos() / 1_000_000.0,
                        lastStats.readGlueNanos() / 1_000_000.0,
                        lastStats.checkFeaturesNanos() / 1_000_000.0,
                        lastStats.emitBytecodeNanos() / 1_000_000.0,
                        lastStats.emitJsonNanos() / 1_000_000.0,
                        lastStats.emittedClasses());
                assertThat(lastStats.steps()).isEqualTo(totalSteps);
                assertThat(lastStats.converters()).isEqualTo(totalConvs);
            }
        }
    }

    private static List<Path> generateProject(Case c, Path srcDir, Path featDir) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.createDirectories(srcDir);
        Files.createDirectories(featDir);
        for (int p = 0; p < c.packages; p++) {
            String pkg = "bench.p" + p;
            Path pkgDir = srcDir.resolve("bench/p" + p);
            Files.createDirectories(pkgDir);
            for (int cl = 0; cl < c.classesPerPkg; cl++) {
                String clsName = "Steps" + cl;
                StringBuilder sb = new StringBuilder();
                sb.append("package ").append(pkg).append(";\n")
                        .append("import io.github.pickleflow.glue.annotation.api.*;\n")
                        .append("public class ").append(clsName).append(" {\n");
                for (int k = 0; k < c.convertersPerClass; k++) {
                    String ptName = "pt_" + p + "_" + cl + "_" + k;
                    sb.append("  public record Val").append(k).append("(String v) {}\n")
                            .append("  @ParameterType(value = \"{").append(ptName)
                            .append("}\", regexps = \"[a-z0-9_-]+\")\n")
                            .append("  public Val").append(k).append(" conv").append(k)
                            .append("(String s) { return new Val").append(k).append("(s); }\n");
                }
                for (int s = 0; s < c.stepsPerClass; s++) {
                    if (s % 2 == 0) {
                        int ck = s % c.convertersPerClass;
                        String ptName = "pt_" + p + "_" + cl + "_" + ck;
                        sb.append("  @Given(\"pkg ").append(p).append(" cls ").append(cl).append(" step ").append(s)
                                .append(" has {").append(ptName).append("} and {int}\")\n")
                                .append("  public void step").append(s).append("(Val").append(ck)
                                .append(" v, int n) {}\n");
                    } else {
                        sb.append("  @When(\"pkg ").append(p).append(" cls ").append(cl).append(" step ").append(s)
                                .append(" runs with {string} and {int}\")\n")
                                .append("  public void step").append(s).append("(String v, int n) {}\n");
                    }
                }
                sb.append("}\n");
                Path file = pkgDir.resolve(clsName + ".java");
                Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
                files.add(file);
            }
            Path fDir = featDir.resolve("bench/p" + p);
            Files.createDirectories(fDir);
            StringBuilder fb = new StringBuilder();
            fb.append("Feature: Bench ").append(p).append("\n");
            for (int sc = 0; sc < c.scenariosPerFeature; sc++) {
                fb.append("\n  Scenario: S").append(sc).append("\n");
                for (int st = 0; st < Math.min(8, c.stepsPerClass); st++) {
                    int cl = sc % c.classesPerPkg;
                    if (st % 2 == 0) {
                        fb.append("    Given pkg ").append(p).append(" cls ").append(cl)
                                .append(" step ").append(st).append(" has foo_123 and ").append(st).append("\n");
                    } else {
                        fb.append("    When pkg ").append(p).append(" cls ").append(cl)
                                .append(" step ").append(st).append(" runs with \"hello\" and ").append(st).append("\n");
                    }
                }
            }
            Files.writeString(fDir.resolve("bench.feature"), fb.toString(), StandardCharsets.UTF_8);
        }
        Path modelDir = srcDir.resolve("bench/model");
        Files.createDirectories(modelDir);
        for (int m = 0; m < c.nonGlueClasses; m++) {
            Path file = modelDir.resolve("Model" + m + ".java");
            Files.writeString(file, "package bench.model;\npublic class Model" + m + " {\n"
                    + "  private final int x = " + m + ";\n"
                    + "  @Override public String toString() { return \"\" + x; }\n"
                    + "  @SuppressWarnings(\"unchecked\") public Object get() { return x; }\n"
                    + "  @Deprecated public int old() { return x; }\n}\n", StandardCharsets.UTF_8);
            files.add(file);
        }
        return files;
    }

    private static long compile(String cp, List<Path> sources, Path outDir, Path genDir) throws IOException {
        Files.createDirectories(outDir);
        Files.createDirectories(genDir);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
        long start = System.nanoTime();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(collector, null, StandardCharsets.UTF_8)) {
            List<String> args = List.of("-proc:none", "-parameters", "-d", outDir.toString(),
                    "-s", genDir.toString(), "-classpath", cp, "-encoding", "UTF-8");
            JavaCompiler.CompilationTask task = javac.getTask(null, fm, collector, args, null,
                    fm.getJavaFileObjectsFromPaths(sources));
            assertThat(task.call()).isTrue();
            return System.nanoTime() - start;
        }
    }
}
