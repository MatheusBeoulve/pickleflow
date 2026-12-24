package com.acme.shop;

import com.acme.shop.support.SimpleObjectContainer;
import io.github.pickleflow.gherkin.dialect.classpath.ClasspathDialects;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.tags.ClasspathVocabulary;
import io.github.pickleflow.indexer.PickleFlowIndexer;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.TestWatcher;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

class SharedFixturesAlignmentTest {

    /** The dialects of the dialect jars on the class path, which the localized fixtures are written in. */
    private static final GherkinDialects DIALECTS = ClasspathDialects.find(Set.of("es", "pt"),
            SharedFixturesAlignmentTest.class.getClassLoader()).dialects();

    private static final Pattern CODE_SUFFIX = Pattern.compile("\\[(?:[a-z0-9.-]+/)?([A-Z0-9_]+)]\\s*$");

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

    /** The visibility fixtures, which {@link VisibilityAlignmentTest} walks. */
    private static final String FIXTURES_TESTED_ELSEWHERE = "visibility/";

    /** The shared fixtures this class's tests read, relative to {@code fixtures/}. */
    private static final Set<String> READ_FIXTURES = ConcurrentHashMap.newKeySet();

    /** This class's tests that passed. */
    private static final Set<String> PASSED_TESTS = ConcurrentHashMap.newKeySet();

    @RegisterExtension
    static final TestWatcher PASSED = new TestWatcher() {
        @Override
        public void testSuccessful(ExtensionContext context) {
            PASSED_TESTS.add(context.getRequiredTestMethod().getName());
        }
    };

    @TempDir
    Path tempRoot;

    /**
     * Once every test of this class has passed, each shared fixture but those left to another suite was read by one:
     * a fixture no test reads would pass unchecked. A run of some tests, or one where some failed, checks nothing.
     */
    @AfterAll
    static void everySharedFixtureIsRead() throws IOException, URISyntaxException {
        long tests = Arrays.stream(SharedFixturesAlignmentTest.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Test.class))
                .count();
        if (PASSED_TESTS.size() < tests) {
            return;
        }
        Path root = fixturesRoot();
        try (Stream<Path> walk = Files.walk(root)) {
            List<String> unread = walk.filter(Files::isRegularFile)
                    .map(file -> root.relativize(file).toString().replace(File.separatorChar, '/'))
                    .filter(fixture -> !fixture.startsWith(FIXTURES_TESTED_ELSEWHERE))
                    .filter(fixture -> !READ_FIXTURES.contains(fixture))
                    .sorted()
                    .toList();
            Assertions.assertThat(unread)
                    .as("shared fixtures no test reads: give each its assertions, or leave it to another suite")
                    .isEmpty();
        }
    }

    /** The {@code fixtures/} directory, from the fixtures' jar or resources directory. */
    private static Path fixturesRoot() throws IOException, URISyntaxException {
        URL anchor = SharedFixturesAlignmentTest.class.getClassLoader()
                .getResource("fixtures/features/passing/standard-gherkin.feature");
        Assertions.assertThat(anchor).as("fixtures on the class path").isNotNull();
        URI uri = anchor.toURI();
        if ("jar".equals(uri.getScheme())) {
            FileSystem jar;
            try {
                jar = FileSystems.newFileSystem(uri, Map.of());
            } catch (FileSystemAlreadyExistsException e) {
                jar = FileSystems.getFileSystem(uri);
            }
            return jar.getPath("/fixtures");
        }
        return Path.of(uri).getParent().getParent().getParent();
    }

    @Test
    void passingSharedFixturesAlignAcrossSyntaxBytecodeProcessorAndRuntime() throws Exception {
        Map<String, String> sources = demoGlueSources();
        sources.put("payments/package-info.java", readFixture("glue/payments/package-info.java"));
        sources.put("payments/PaymentGlue.java", readFixture("glue/payments/PaymentGlue.java"));
        sources.put("refunds/package-info.java", readFixture("glue/refunds/package-info.java"));
        sources.put("refunds/RefundGlue.java", readFixture("glue/refunds/RefundGlue.java"));

        Map<String, String> features = new LinkedHashMap<>();
        for (String feature : PASSING_DEMO_FEATURES) {
            String targetName = "features/" + feature.substring("passing/".length());
            features.put(targetName, readFixture("features/" + feature));
        }
        features.put("payments/package-payments.feature",
                readFixture("features/passing/payments/package-payments.feature"));
        features.put("refunds/package-refunds.feature",
                readFixture("features/passing/refunds/package-refunds.feature"));

        Path workDir = tempRoot.resolve("passing");
        CompilationResult compiled = compileFixtures(workDir, "shared-passing", sources, features, List.of());

        Assertions.assertThat(compiled.succeeded()).as("Compilation output: %s", compiled.allMessages()).isTrue();
        Assertions.assertThat(compiled.errorCodes()).isEmpty();
        Assertions.assertThat(compiled.warningCodes()).isEmpty();

        ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan(List.of(compiled.classesDir()));
        Assertions.assertThat(scan.problems()).isEmpty();

        GherkinLanguage syntax = GherkinLanguage.builder()
                .dialects(DIALECTS)
                .tagTypes(scan.vocabulary().tagTypes())
                .build();
        for (Map.Entry<String, String> entry : features.entrySet()) {
            List<Diagnostic> diagnostics = syntax.diagnostics(syntax.parse(entry.getValue()));
            Assertions.assertThat(diagnostics)
                    .as("Syntax diagnostics for %s", entry.getKey())
                    .isEmpty();
        }

        try (URLClassLoader loader = isolatedLoader(compiled.classesDir())) {
            SimpleObjectContainer objects = new SimpleObjectContainer();
            DefaultEngine engine = new DefaultEngine(4, Clock.systemUTC());

            Result result = Launcher.builder(engine, objects)
                    .discover(loader)
                    .parallelism(4)
                    .build()
                    .run();

            Assertions.assertThat(result.status()).isEqualTo(Status.PASSED);

            Class<?> shopHooksClass = Class.forName("demo.ShopHooks", true, loader);
            @SuppressWarnings("unchecked")
            List<String> hookEvents = (List<String>) shopHooksClass.getField("EVENTS").get(null);
            Assertions.assertThat(hookEvents).contains(
                    "around:run:before",
                    "around:run:after",
                    "around:feature:Hooks Policies And Constraints",
                    "around:rule:Protected Catalog Rules",
                    "around:smoke:Retried With Lock",
                    "around:smoke:Concurrent Reader",
                    "observer:scenario:Retried With Lock:PASSED"
            );
        }
    }

    @Test
    void warningSharedFixturesEmitExactExpectedProblemCodesAcrossTools() throws Exception {
        assertWarningFixture("warnings/deprecated-usage.feature", List.of("META_TAG_DEPRECATED", "STEP_DEPRECATED"));
        assertWarningFixture("warnings/deprecated-java-annotations.feature",
                List.of("META_TAG_DEPRECATED", "STEP_DEPRECATED"));
        assertWarningFixture("warnings/outline-and-lints.feature", List.of(
                "NAME_MISSING",
                "SCENARIO_WITHOUT_STEPS",
                "OUTLINE_WITHOUT_EXAMPLES",
                "OUTLINE_UNKNOWN_PARAMETER",
                "STEP_UNIMPLEMENTED"
        ));
        assertWarningFixture("warnings/extended-without-header.feature", List.of("EXTENDED_SYNTAX_WITHOUT_HEADER"));
        assertWarningFixture("warnings/no-feature.feature", List.of("NO_FEATURE"));
        assertWarningFixture("warnings/repeated-feature-name.feature", List.of("FEATURE_NAME_REPEATED"));
        assertWarningFixture("warnings/outline-row-step-mismatch.feature", List.of("STEP_UNIMPLEMENTED"));
        assertWarningFixture("warnings/multiple-lint-warnings.feature", List.of(
                "NAME_MISSING",
                "NAME_MISSING",
                "NAME_MISSING",
                "SCENARIO_WITHOUT_STEPS",
                "OUTLINE_WITHOUT_EXAMPLES",
                "SCENARIO_WITHOUT_STEPS",
                "SCENARIO_WITHOUT_STEPS"
        ));
        assertWarningFixture("warnings/all-caps-and-mixed-case-warnings.feature",
                List.of("OUTLINE_WITHOUT_EXAMPLES", "STEP_UNIMPLEMENTED"));
    }

    @Test
    void failingSharedFixturesEmitExpectedErrorsAndRuntimeFailureAligns() throws Exception {
        assertFailingCompileFixture("failing/syntax-errors.feature", List.of(
                "TAGS_ON_BACKGROUND",
                "ROW_WIDTH",
                "STEP_AFTER_EXAMPLES",
                "DOCSTRING_NOT_CLOSED"
        ));
        assertFailingCompileFixture("failing/header-and-directive-errors.feature", List.of(
                "UNKNOWN_LANGUAGE",
                "EXTENDED_FLAG_INVALID",
                "UNEXPECTED_HEADER",
                "UNEXPECTED_STEP",
                "BACKGROUND_MISPLACED"
        ));
        assertFailingCompileFixture("failing/tag-syntax-errors.feature", List.of(
                "TAGS_NOT_SEPARATED",
                "TAG_WITHOUT_NAME",
                "ATTRIBUTE_REPEATED",
                "NULL_VALUE",
                "ESCAPE_INVALID",
                "UNEXPECTED_TOKEN",
                "TAG_NOT_CLOSED",
                "TAGS_WITHOUT_ELEMENT"
        ));
        assertFailingCompileFixture("failing/table-and-argument-errors.feature", List.of(
                "UNEXPECTED_TABLE",
                "UNEXPECTED_DOCSTRING",
                "ROW_NOT_CLOSED",
                "ARGUMENT_REPEATED",
                "ARGUMENT_WITHOUT_STEP"
        ));
        assertFailingCompileFixture("failing/meta-tag-errors.feature", List.of(
                "META_TAG_NOT_ALLOWED_HERE",
                "META_TAG_ATTRIBUTE_MISSING",
                "META_TAG_UNKNOWN_ATTRIBUTE",
                "META_TAG_ATTRIBUTE_INVALID",
                "META_TAG_REPEATED"
        ));
        assertFailingCompileFixture("failing/step-errors.feature", List.of(
                "STEP_AMBIGUOUS",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH"
        ));
        assertFailingCompileFixture("failing/stray-text-and-rule-background-errors.feature", List.of(
                "UNEXPECTED_TEXT",
                "BACKGROUND_MISPLACED",
                "BACKGROUND_MISPLACED"
        ));
        assertFailingCompileFixture("failing/more-tag-errors.feature", List.of(
                "NOT_A_TAG",
                "TAG_TOO_DEEP",
                "META_TAG_UNKNOWN_ATTRIBUTE"
        ));
        assertFailingCompileFixture("failing/cross-argument-mismatch.feature", List.of(
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH",
                "STEP_ARGUMENT_MISMATCH"
        ));
        assertFailingCompileFixture("failing/tag-behavior-errors.feature", List.of(
                "META_TAG_ATTRIBUTE_MISSING",
                "META_TAG_ATTRIBUTE_INVALID",
                "META_TAG_ATTRIBUTE_INVALID"
        ));

        String invalidJsonText = readFixture("features/failing/invalid-docstring-json.feature");
        CompilationResult compiled = compileFixtures(
                tempRoot.resolve("invalid-json"),
                "invalid-json",
                demoGlueSources(),
                Map.of("features/invalid-docstring-json.feature", invalidJsonText),
                List.of()
        );
        Assertions.assertThat(compiled.succeeded()).as("Compilation output: %s", compiled.allMessages()).isTrue();
        Assertions.assertThat(compiled.warningCodes()).isEmpty();

        ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan(List.of(compiled.classesDir()));
        GherkinLanguage syntax = GherkinLanguage.builder()
                .dialects(DIALECTS)
                .tagTypes(scan.vocabulary().tagTypes())
                .build();
        Assertions.assertThat(syntax.diagnostics(syntax.parse(invalidJsonText))).isEmpty();

        try (URLClassLoader loader = isolatedLoader(compiled.classesDir())) {
            SimpleObjectContainer objects = new SimpleObjectContainer();
            DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());
            List<Event> events = new CopyOnWriteArrayList<>();

            Result result = Launcher.builder(engine, objects)
                    .discover(loader)
                    .listener(events::add)
                    .build()
                    .run();

            Assertions.assertThat(result.status()).isEqualTo(Status.FAILED);
            Assertions.assertThat(events).anyMatch(event -> event instanceof Completed completed
                    && completed.node().descriptor().kind() == Descriptor.Kind.SCENARIO
                    && completed.result().status() == Status.FAILED
                    && completed.result().failure() instanceof IllegalArgumentException);
        }
    }

    @Test
    void libraryVisibilityGlueCrossesModulesAndWrapsDownstreamRuns() throws Exception {
        Path libWork = tempRoot.resolve("shared-lib");
        CompilationResult libResult = compileFixtures(
                libWork,
                "shared-lib",
                Map.of("sharedlib/LibraryGlue.java", readFixture("glue/sharedlib/LibraryGlue.java")),
                Map.of(),
                List.of()
        );
        Assertions.assertThat(libResult.succeeded()).as("Lib compile: %s", libResult.allMessages()).isTrue();

        Path appWork = tempRoot.resolve("downstream-app");
        Map<String, String> appSources = Map.of("app/AppHooks.java", """
                package app;

                import io.github.pickleflow.glue.annotation.api.Around;
                import io.github.pickleflow.platform.api.Execution;
                import sharedlib.LibraryGlue;

                public class AppHooks {

                    @Around(scope = "run", order = 10)
                    public void appRun(Execution run) throws Throwable {
                        LibraryGlue.LOG.add("app:around:before");
                        try {
                            run.proceed();
                        } finally {
                            LibraryGlue.LOG.add("app:around:after");
                        }
                    }
                }
                """);
        Map<String, String> appFeatures = Map.of("features/library-consumer.feature", """
                Feature: Consume Library Glue
                  Scenario: Shared token step
                    Given a shared library token TOK-42
                """);
        CompilationResult appResult = compileFixtures(
                appWork,
                "downstream-app",
                appSources,
                appFeatures,
                List.of(libResult.classesDir())
        );
        Assertions.assertThat(appResult.succeeded()).as("App compile: %s", appResult.allMessages()).isTrue();
        Assertions.assertThat(appResult.warningCodes()).isEmpty();

        try (URLClassLoader loader = isolatedLoader(appResult.classesDir(), libResult.classesDir())) {
            SimpleObjectContainer objects = new SimpleObjectContainer();
            DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());

            Result result = Launcher.builder(engine, objects)
                    .discover(loader)
                    .build()
                    .run();

            Assertions.assertThat(result.status()).isEqualTo(Status.PASSED);
            Class<?> libClass = Class.forName("sharedlib.LibraryGlue", true, loader);
            @SuppressWarnings("unchecked")
            List<String> log = (List<String>) libClass.getField("LOG").get(null);
            Assertions.assertThat(log).containsExactly(
                    "lib:around:before",
                    "app:around:before",
                    "lib:step:TOK-42",
                    "app:around:after",
                    "lib:around:after"
            );
        }
    }

    private void assertWarningFixture(String fixtureRelative, List<String> expectedWarnings) throws IOException {
        String slug = fixtureRelative.replace('/', '-').replace(".feature", "");
        String text = readFixture("features/" + fixtureRelative);
        CompilationResult compiled = compileFixtures(
                tempRoot.resolve("warn-" + slug),
                "warn-" + slug,
                demoGlueSources(),
                Map.of("features/" + fixtureRelative, text),
                List.of()
        );
        Assertions.assertThat(compiled.succeeded()).as("Compile %s: %s", fixtureRelative, compiled.allMessages()).isTrue();
        Assertions.assertThat(compiled.errorCodes()).isEmpty();
        Assertions.assertThat(compiled.warningCodes())
                .as("Warnings for %s (%s)", fixtureRelative, compiled.allMessages())
                .containsExactlyInAnyOrderElementsOf(expectedWarnings);

        ClasspathVocabulary.Scan scan = ClasspathVocabulary.scan(List.of(compiled.classesDir()));
        GherkinLanguage syntax = GherkinLanguage.builder()
                .dialects(DIALECTS)
                .tagTypes(scan.vocabulary().tagTypes())
                .build();
        List<String> syntaxCodes = syntax.diagnostics(syntax.parse(text)).stream()
                .map(diagnostic -> diagnostic.problem().name())
                .toList();
        Assertions.assertThat(expectedWarnings).containsAll(syntaxCodes);
    }

    private void assertFailingCompileFixture(String fixtureRelative, List<String> expectedErrors) throws IOException {
        String slug = fixtureRelative.replace('/', '-').replace(".feature", "");
        String text = readFixture("features/" + fixtureRelative);
        CompilationResult compiled = compileFixtures(
                tempRoot.resolve("fail-" + slug),
                "fail-" + slug,
                demoGlueSources(),
                Map.of("features/" + fixtureRelative, text),
                List.of()
        );
        Assertions.assertThat(compiled.succeeded())
                .as("Expected failure for %s: %s", fixtureRelative, compiled.allMessages())
                .isFalse();
        Assertions.assertThat(compiled.errorCodes())
                .as("Errors for %s (%s)", fixtureRelative, compiled.allMessages())
                .containsAll(expectedErrors);
    }

    private static Map<String, String> demoGlueSources() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        for (String file : DEMO_GLUE_FILES) {
            sources.put("demo/" + file, readFixture("glue/demo/" + file));
        }
        return sources;
    }

    static CompilationResult compileFixtures(
            Path workDir,
            String projectName,
            Map<String, String> javaSources,
            Map<String, String> featureResources,
            List<Path> extraClasspath) throws IOException {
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
        for (Map.Entry<String, String> entry : featureResources.entrySet()) {
            Path target = classesDir.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
        }

        List<String> classpathEntries = new ArrayList<>();
        for (Path extra : extraClasspath) {
            classpathEntries.add(extra.toString());
        }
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
            classpathEntries.add(entry);
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assertions.assertThat(compiler).isNotNull();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        boolean ok;
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, Locale.ROOT,
                StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(sourceFiles);
            List<String> options = List.of(
                    "-d", classesDir.toString(),
                    "-s", generatedDir.toString(),
                    "-cp", String.join(File.pathSeparator, classpathEntries),
                    "-proc:none",
                    "-parameters"
            );
            JavaCompiler.CompilationTask task = compiler.getTask(null, fileManager, diagnostics, options, null, units);
            ok = Boolean.TRUE.equals(task.call());
        }

        List<String> errorCodes = new ArrayList<>();
        List<String> warningCodes = new ArrayList<>();
        List<String> allMessages = new ArrayList<>();
        List<SourceError> sourceErrors = new ArrayList<>();
        for (javax.tools.Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            String message = diagnostic.getMessage(Locale.ROOT);
            allMessages.add(diagnostic.getKind() + ": " + message);
            if (diagnostic.getKind() == javax.tools.Diagnostic.Kind.ERROR && diagnostic.getSource() != null) {
                Path source = Path.of(diagnostic.getSource().toUri()).toAbsolutePath().normalize();
                Path root = javaDir.toAbsolutePath().normalize();
                if (source.startsWith(root)) {
                    sourceErrors.add(new SourceError(root.relativize(source).toString().replace(File.separatorChar, '/'),
                            message));
                }
            }
            Matcher matcher = CODE_SUFFIX.matcher(message);
            if (matcher.find()) {
                String code = matcher.group(1);
                if (diagnostic.getKind() == javax.tools.Diagnostic.Kind.ERROR) {
                    errorCodes.add(code);
                } else if (diagnostic.getKind() == javax.tools.Diagnostic.Kind.WARNING
                        || diagnostic.getKind() == javax.tools.Diagnostic.Kind.MANDATORY_WARNING) {
                    warningCodes.add(code);
                }
            }
        }
        if (ok) {
            PickleFlowIndexer.Result indexed = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                    projectName,
                    List.of(classesDir),
                    classesDir,
                    classpathEntries.stream().map(Path::of).toList(),
                    List.of(classesDir)));
            ok = indexed.success();
            for (String error : indexed.errors()) {
                allMessages.add("ERROR: " + error);
                Matcher matcher = CODE_SUFFIX.matcher(error);
                if (matcher.find()) {
                    errorCodes.add(matcher.group(1));
                }
                int colon = error.indexOf(':');
                if (colon > 0) {
                    String owner = error.substring(0, colon);
                    int hash = owner.indexOf('#');
                    if (hash > 0) {
                        owner = owner.substring(0, hash);
                    }
                    int dollar = owner.indexOf('$');
                    if (dollar > 0) {
                        owner = owner.substring(0, dollar);
                    }
                    String rel = owner.replace('.', '/') + ".java";
                    if (Files.isRegularFile(javaDir.resolve(rel))) {
                        sourceErrors.add(new SourceError(rel, error));
                    }
                }
            }
            for (String warning : indexed.warnings()) {
                allMessages.add("WARNING: " + warning);
                Matcher matcher = CODE_SUFFIX.matcher(warning);
                if (matcher.find()) {
                    warningCodes.add(matcher.group(1));
                }
            }
        }
        return new CompilationResult(ok, classesDir, List.copyOf(errorCodes), List.copyOf(warningCodes),
                List.copyOf(allMessages), List.copyOf(sourceErrors));
    }

    private static @org.jspecify.annotations.Nullable Path testClassesRoot() {
        var source = SharedFixturesAlignmentTest.class.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) {
            return null;
        }
        try {
            return Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static URLClassLoader isolatedLoader(Path... classDirs) throws IOException {
        URL[] urls = new URL[classDirs.length];
        for (int i = 0; i < classDirs.length; i++) {
            urls[i] = classDirs[i].toUri().toURL();
        }
        ClassLoader parent = SharedFixturesAlignmentTest.class.getClassLoader();
        ClassLoader filteredParent = new ClassLoader(parent) {
            @Override
            public @org.jspecify.annotations.Nullable URL getResource(String name) {
                return name.startsWith("META-INF/services/io.github.pickleflow.platform.api.") ? null : super.getResource(name);
            }

            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return name.startsWith("META-INF/services/io.github.pickleflow.platform.api.")
                        ? Collections.emptyEnumeration()
                        : super.getResources(name);
            }
        };
        return new URLClassLoader(urls, filteredParent);
    }

    private static String readFixture(String relativePath) throws IOException {
        READ_FIXTURES.add(relativePath);
        try (InputStream stream = SharedFixturesAlignmentTest.class.getClassLoader()
                .getResourceAsStream("fixtures/" + relativePath)) {
            if (stream == null) {
                throw new IllegalArgumentException("Missing fixture resource: fixtures/" + relativePath);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    record CompilationResult(
            boolean succeeded,
            Path classesDir,
            List<String> errorCodes,
            List<String> warningCodes,
            List<String> allMessages,
            List<SourceError> sourceErrors
    ) {}

    /**
     * An error the compiler reported on a source file.
     *
     * @param relativePath the file, relative to the compiled sources' root, with {@code /} separators
     * @param message      what it reported
     */
    record SourceError(String relativePath, String message) {}
}
