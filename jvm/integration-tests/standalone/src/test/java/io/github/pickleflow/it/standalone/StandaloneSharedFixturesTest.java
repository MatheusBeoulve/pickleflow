package io.github.pickleflow.it.standalone;

import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.indexer.PickleFlowIndexer;
import io.github.pickleflow.reporting.junitxml.JUnitXmlReporter;
import io.github.pickleflow.runner.core.PickleFlowRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class StandaloneSharedFixturesTest {

    private static final List<String> DEMO_GLUE_FILES = List.of(
            "Arrange.java",
            "BrowserPool.java",
            "Contact.java",
            "ConversionsGlue.java",
            "Issue.java",
            "LegacyTag.java",
            "OldJavaTag.java",
            "Owner.java",
            "ResourceLock.java",
            "Retry.java",
            "RetryPolicy.java",
            "ShopGlue.java",
            "ShopHooks.java",
            "Smoke.java"
    );

    private static final List<String> PASSING_DEMO_FEATURES = List.of(
            "passing/standard-gherkin.feature",
            "passing/extended-gherkin.feature",
            "passing/case-insensitive-keywords.feature",
            "passing/rich-extended-tags.feature",
            "passing/localized-dialects.feature",
            "passing/descriptions-and-star-steps.feature",
            "passing/multi-feature-and-mixed-directives.feature",
            "passing/nested-meta-tags-and-composed-steps.feature",
            "passing/rule-backgrounds-and-comments.feature",
            "passing/unicode-and-single-quoted-tags.feature",
            "passing/hooks-policies-and-constraints.feature",
            "passing/conversions-and-disambiguation.feature"
    );

    @Test
    void runsAllPassingSharedFixturesAndQueryFilterEndToEndThroughStandaloneStarter(@TempDir Path tempDir)
            throws Exception {
        Path classesDir = compilePassingFixtures(tempDir.resolve("build"));
        Path xmlDir = tempDir.resolve("xml-report");

        try (URLClassLoader loader = isolatedLoader(classesDir)) {
            Result result = PickleFlowRuntime.builder(loader)
                    .overrides(Map.of(
                            PickleFlowRuntime.PARALLELISM_KEY, "4",
                            JUnitXmlReporter.OUTPUT_DIR_KEY, xmlDir.toString()
                    ))
                    .build()
                    .run();

            assertThat(result.status()).isEqualTo(Status.PASSED);

            Path xmlFile = xmlDir.resolve("TEST-pickleflow.xml");
            assertThat(Files.isRegularFile(xmlFile)).isTrue();
            String xml = Files.readString(xmlFile, StandardCharsets.UTF_8);
            assertThat(xml)
                    .contains("<testsuite")
                    .contains("failures=\"0\"")
                    .contains("Hooks Policies And Constraints")
                    .contains("Descriptions And Star Steps");

            Class<?> shopHooks = Class.forName("demo.ShopHooks", true, loader);
            @SuppressWarnings("unchecked")
            List<String> hookEvents = (List<String>) shopHooks.getField("EVENTS").get(null);
            assertThat(hookEvents).contains(
                    "around:run:before",
                    "around:run:after",
                    "around:feature:Hooks Policies And Constraints",
                    "around:rule:Protected Catalog Rules",
                    "around:smoke:Retried With Lock",
                    "around:smoke:Concurrent Reader",
                    "observer:scenario:Retried With Lock:PASSED"
            );

            Container filteredPlan = PickleFlowRuntime.discoverPlan(
                    loader, Map.of(PickleFlowRuntime.QUERY_KEY, "@smoke"), node -> true);
            List<String> scenarioNames = collectScenarioNames(filteredPlan);
            assertThat(scenarioNames).isNotEmpty();
            assertThat(scenarioNames).contains("Retried With Lock", "Concurrent Reader");

            Path filteredXmlDir = tempDir.resolve("xml-filtered");
            Result filteredResult = PickleFlowRuntime.builder(loader)
                    .overrides(Map.of(
                            PickleFlowRuntime.QUERY_KEY, "@smoke",
                            JUnitXmlReporter.OUTPUT_DIR_KEY, filteredXmlDir.toString()
                    ))
                    .build()
                    .run();
            assertThat(filteredResult.status()).isEqualTo(Status.PASSED);
        }
    }

    private static List<String> collectScenarioNames(Node node) {
        List<String> names = new ArrayList<>();
        if (node.descriptor().kind() == Descriptor.Kind.SCENARIO) {
            names.add(node.descriptor().name());
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                names.addAll(collectScenarioNames(child));
            }
        }
        return names;
    }

    static Path compilePassingFixturesForIntegration(Path workDir) throws IOException {
        return compilePassingFixtures(workDir);
    }

    static URLClassLoader isolatedLoaderForIntegration(Path classesDir) throws IOException {
        return isolatedLoader(classesDir);
    }

    private static Path compilePassingFixtures(Path workDir) throws IOException {
        Map<String, String> javaSources = new LinkedHashMap<>();
        for (String file : DEMO_GLUE_FILES) {
            javaSources.put("demo/" + file, readFixture("glue/demo/" + file));
        }
        javaSources.put("payments/package-info.java", readFixture("glue/payments/package-info.java"));
        javaSources.put("payments/PaymentGlue.java", readFixture("glue/payments/PaymentGlue.java"));
        javaSources.put("refunds/package-info.java", readFixture("glue/refunds/package-info.java"));
        javaSources.put("refunds/RefundGlue.java", readFixture("glue/refunds/RefundGlue.java"));

        Map<String, String> features = new LinkedHashMap<>();
        for (String feature : PASSING_DEMO_FEATURES) {
            features.put("features/" + feature.substring("passing/".length()), readFixture("features/" + feature));
        }
        features.put("payments/package-payments.feature",
                readFixture("features/passing/payments/package-payments.feature"));
        features.put("refunds/package-refunds.feature",
                readFixture("features/passing/refunds/package-refunds.feature"));

        Path javaDir = workDir.resolve("src");
        Path classesDir = workDir.resolve("classes");
        Path generatedDir = workDir.resolve("generated");
        Files.createDirectories(javaDir);
        Files.createDirectories(classesDir);
        Files.createDirectories(generatedDir);

        List<Path> sourceFiles = new ArrayList<>();
        for (Map.Entry<String, String> entry : javaSources.entrySet()) {
            Path target = javaDir.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
            sourceFiles.add(target);
        }
        for (Map.Entry<String, String> entry : features.entrySet()) {
            Path target = classesDir.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
        }

        List<String> classpath = new ArrayList<>();
        Path testClassesRoot = testClassesRoot();
        Path ownGeneratedIndex = testClassesRoot == null ? null
                : testClassesRoot.resolve("../../../generated/pickleflow/test").normalize();
        for (String entry : System.getProperty("java.class.path", "").split(Pattern.quote(File.pathSeparator))) {
            if (entry.isBlank()) {
                continue;
            }
            Path normalized = Path.of(entry).toAbsolutePath().normalize();
            if (testClassesRoot != null && normalized.equals(testClassesRoot)) {
                continue;
            }
            if (ownGeneratedIndex != null && normalized.equals(ownGeneratedIndex)) {
                continue;
            }
            // The fixtures are a project of their own, on PickleFlow alone: the bookstore testkit is not theirs.
            if (isGlueLibrary(normalized)) {
                continue;
            }
            classpath.add(entry);
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).isNotNull();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        boolean ok;
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(sourceFiles);
            List<String> options = List.of(
                    "-d", classesDir.toString(),
                    "-s", generatedDir.toString(),
                    "-cp", String.join(File.pathSeparator, classpath),
                    "-proc:none",
                    "-parameters"
            );
            JavaCompiler.CompilationTask task = compiler.getTask(null, fileManager, diagnostics, options, null, units);
            ok = Boolean.TRUE.equals(task.call());
        }
        List<String> messages = diagnostics.getDiagnostics().stream()
                .map(d -> d.getKind() + ": " + d.getMessage(Locale.ROOT))
                .toList();
        assertThat(ok).as("Compilation failed: %s", messages).isTrue();
        PickleFlowIndexer.Result indexed = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                "standalone-shared-fixtures",
                List.of(classesDir),
                classesDir,
                classpath.stream().map(Path::of).toList(),
                List.of(classesDir)));
        assertThat(indexed.errors()).as("Indexing failed: %s", indexed.errors()).isEmpty();
        assertThat(indexed.warnings()).as("Indexing warnings: %s", indexed.warnings()).isEmpty();
        return classesDir;
    }

    private static boolean isGlueLibrary(Path entry) throws IOException {
        if (Files.isDirectory(entry)) {
            return Files.exists(entry.resolve(PickleFlowIndexer.PROJECT_MARKER));
        }
        if (!Files.isRegularFile(entry)) {
            return false;
        }
        try (JarFile jar = new JarFile(entry.toFile())) {
            return jar.getEntry(PickleFlowIndexer.PROJECT_MARKER) != null;
        }
    }

    private static URLClassLoader isolatedLoader(Path classesDir) throws IOException {
        ClassLoader parent = StandaloneSharedFixturesTest.class.getClassLoader();
        ClassLoader filteredParent = new ClassLoader(parent) {
            @Override
            public URL getResource(String name) {
                return name.startsWith("META-INF/services/io.github.pickleflow.platform.api.") ? null
                        : super.getResource(name);
            }

            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return name.startsWith("META-INF/services/io.github.pickleflow.platform.api.")
                        ? Collections.emptyEnumeration()
                        : super.getResources(name);
            }
        };
        return new URLClassLoader(new URL[]{classesDir.toUri().toURL()}, filteredParent);
    }

    private static Path testClassesRoot() {
        var source = StandaloneSharedFixturesTest.class.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) {
            return null;
        }
        try {
            return Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readFixture(String relative) throws IOException {
        try (InputStream in = StandaloneSharedFixturesTest.class.getResourceAsStream("/fixtures/" + relative)) {
            if (in == null) {
                throw new IOException("Missing fixture resource: /fixtures/" + relative);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
