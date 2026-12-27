package io.github.pickleflow.intellij.java;

import com.intellij.execution.DefaultExecutionResult;
import com.intellij.execution.ExecutionResult;
import com.intellij.execution.Executor;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.execution.process.ProcessAdapter;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.TestTreeView;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.roots.SourceFolder;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.intellij.java.execution.FailedStepInspection;
import io.github.pickleflow.intellij.java.execution.PickleFlowConsoleProperties;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfiguration;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfigurationProducer;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunLineMarkerContributor;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunProfileState;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunSupport;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeSettings;
import io.github.pickleflow.intellij.java.execution.RerunTargets;
import io.github.pickleflow.intellij.java.execution.RunState;
import org.jetbrains.jps.model.java.JavaResourceRootType;
import org.jetbrains.jps.model.java.JavaSourceRootType;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JTree;
import javax.swing.tree.TreePath;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * End-to-end integration test executing a real compiled PickleFlow project through the IntelliJ plugin's gutter
 * marker, run configuration producer, {@link PickleFlowRunProfileState}, the TeamCity reporter the project's runner
 * carries, and {@code SMTestRunner} test tree.
 */
public class PickleFlowEndToEndExecutionIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    private static final String FEATURE_SOURCE = """
            # extended: true
            Feature: Sample Cart

              Scenario: Passes cleanly
                Given a cart with 1 item

              Scenario: Fails assertion
                Given a cart that fails

              Scenario: Marked pending
                Given a cart that is pending

              @SkipMe
              Scenario: Skipped before start
                Given a cart with 1 item

              Scenario: Hook breaks after
                Given a cart with 1 item

              Rule: Quantities
                Scenario Outline: Positive counts
                  Given a cart with <count> item

                  Examples:
                    | count |
                    | 1     |
                    | 2     |
            """;

    private static final String SKIP_ME_SOURCE = """
            package sample;

            import io.github.pickleflow.gherkin.annotation.api.Meta;
            import io.github.pickleflow.gherkin.model.tag.MetaTarget;
            import io.github.pickleflow.platform.api.PolicyBy;

            import java.lang.annotation.Retention;
            import java.lang.annotation.RetentionPolicy;

            @Retention(RetentionPolicy.RUNTIME)
            @Meta(targets = {MetaTarget.SCENARIO})
            @PolicyBy(SkipPolicy.class)
            public @interface SkipMe {}
            """;

    private static final String SKIP_POLICY_SOURCE = """
            package sample;

            import io.github.pickleflow.platform.api.Execution;
            import io.github.pickleflow.platform.api.Middleware;

            public final class SkipPolicy implements Middleware {

                public SkipPolicy(SkipMe tag) {}

                @Override
                public void execute(Execution execution) {
                    // Intentionally do not call proceed() so the scenario completes SKIPPED without starting.
                }
            }
            """;

    private static final String GLUE_SOURCE = """
            package sample;

            import io.github.pickleflow.glue.annotation.api.Given;
            import io.github.pickleflow.platform.api.PendingException;

            public class CartSteps {

                @Given("a cart with {int} item")
                public void cartWithItem(int count) {
                    if (count <= 0) {
                        throw new AssertionError("Expected positive count");
                    }
                }

                @Given("a cart that fails")
                public void cartFails() {
                    throw new AssertionError("intentional boom");
                }

                @Given("a cart that is pending")
                public void cartPending() {
                    throw new PendingException("work in progress");
                }
            }
            """;

    private static final String HOOKS_SOURCE = """
            package sample;

            import io.github.pickleflow.glue.annotation.api.Around;
            import io.github.pickleflow.platform.api.Execution;

            public class CartHooks {

                @Around(scope = "scenario")
                public void openCart(Execution scenario) throws Throwable {
                    scenario.proceed();
                    if (scenario.node().descriptor().name().equals("Hook breaks after")) {
                        throw new IllegalStateException("hook broke after");
                    }
                }
            }
            """;

    private Path tempBuildDir;

    @Override
    protected void setUp() throws Exception {
        tempBuildDir = Files.createTempDirectory("pickleflow-ij-e2e");
        super.setUp();
    }

    @Override
    protected void tearDown() throws Exception {
        Path buildDir = tempBuildDir; // the platform's tearDown clears the test's fields
        try {
            PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons(false);
        } catch (Throwable e) {
            addSuppressedException(e);
        }
        try {
            super.tearDown();
        } finally {
            if (Files.exists(buildDir)) {
                try (Stream<Path> walk = Files.walk(buildDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // best effort cleanup
                        }
                    });
                }
            }
        }
    }

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return new DefaultLightProjectDescriptor() {
            @Override
            public Sdk getSdk() {
                String jdkHome = System.getProperty("pickleflow.jdk.home", System.getProperty("java.home"));
                return JavaSdk.getInstance().createJdk("TestJDK", jdkHome, false);
            }

            @Override
            public void configureModule(Module module,
                                        ModifiableRootModel model,
                                        ContentEntry contentEntry) {
                super.configureModule(module, model, contentEntry);
                VirtualFile contentRoot = contentEntry.getFile();
                if (contentRoot != null) {
                    for (SourceFolder folder : List.of(contentEntry.getSourceFolders())) {
                        contentEntry.removeSourceFolder(Objects.requireNonNull(folder));
                    }
                    try {
                        VirtualFile testJava = createChildDir(contentRoot, "test-java");
                        VirtualFile testResources = createChildDir(contentRoot, "test-resources");
                        contentEntry.addSourceFolder(testJava, JavaSourceRootType.TEST_SOURCE);
                        contentEntry.addSourceFolder(testResources, JavaResourceRootType.TEST_RESOURCE);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
                List<Path> runnerJars = splitPaths("pickleflow.runner.jars");
                int idx = 0;
                for (Path jar : runnerJars) {
                    PsiTestUtil.addLibrary(
                            model,
                            "pickleflow-runner-" + idx++,
                            jar.getParent().toString(),
                            jar.getFileName().toString());
                }
                try {
                    Path compiledClasses = compileSampleFixture(tempBuildDir, runnerJars);
                    VirtualFile outVf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(compiledClasses);
                    assertNotNull("Expected compiled output directory at " + compiledClasses, outVf);
                    CompilerModuleExtension compiler = model.getModuleExtension(CompilerModuleExtension.class);
                    compiler.inheritCompilerOutputPath(false);
                    compiler.setCompilerOutputPathForTests(outVf);
                    compiler.setCompilerOutputPath(outVf);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }

    public void testRunsFeatureFromGutterIntoSMTestRunnerTree() throws Exception {
        myFixture.addFileToProject("test-java/sample/SkipMe.java", SKIP_ME_SOURCE);
        myFixture.addFileToProject("test-java/sample/SkipPolicy.java", SKIP_POLICY_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartSteps.java", GLUE_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartHooks.java", HOOKS_SOURCE);
        PsiFile feature = myFixture.addFileToProject("test-resources/features/sample.feature", FEATURE_SOURCE);

        PsiElement featureKeyword = feature.findElementAt(feature.getText().indexOf("Feature:"));
        assertNotNull(featureKeyword);
        assertTrue(PickleFlowRunSupport.isRunnableKeywordToken(featureKeyword));
        assertNotNull("Expected gutter Run icon on Feature keyword",
                new PickleFlowRunLineMarkerContributor().getInfo(featureKeyword));

        PickleFlowRunConfigurationProducer producer = new PickleFlowRunConfigurationProducer();
        var fromContext = producer.createConfigurationFromContext(new ConfigurationContext(featureKeyword));
        assertNotNull("Producer should create run configuration from Feature keyword", fromContext);

        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) fromContext.getConfiguration();
        config.checkConfiguration();

        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        PickleFlowTestTreeSettings.TestTreeDetail previous = settings.testTreeDetail();
        settings.showArounds(true);
        RunOutcome outcome;
        try {
            outcome = executeConfiguration(config);
        } finally {
            settings.testTreeDetail(previous);
        }
        try {
            SMTestProxy.SMRootTestProxy root = outcome.root();
            String diagnostics = outcome.diagnostics();

            assertEquals("Expected non-zero exit code due to failing scenario.\n" + diagnostics,
                    Integer.valueOf(1), outcome.exitCode());
            assertFalse("Expected TeamCity test tree to contain Sample Cart suite.\n" + diagnostics,
                    root.getChildren().isEmpty());

            SMTestProxy featureSuite = findByName(root, "Sample Cart");
            assertNotNull("Expected 'Sample Cart' suite node.\n" + diagnostics, featureSuite);

            SMTestProxy passed = findByName(featureSuite, "Passes cleanly");
            assertNotNull("Expected passing scenario.\n" + diagnostics, passed);
            assertTrue("Expected passing scenario to be passed.\n" + diagnostics, passed.isPassed());
            assertEquals("pickleflow://features/sample.feature:4", passed.getLocationUrl());
            assertEquals("scenario", passed.getMetainfo());
            SMTestProxy passedHook = child(passed, "CartHooks.openCart (around)", diagnostics);
            assertTrue("Expected the around to be a suite.\n" + diagnostics, passedHook.isSuite());
            assertEquals("around", passedHook.getMetainfo());
            SMTestProxy passedStep = child(passedHook, "Given a cart with 1 item", diagnostics);
            assertTrue("Expected the step to pass.\n" + diagnostics, passedStep.isPassed());
            assertEquals("pickleflow://features/sample.feature:5", passedStep.getLocationUrl());
            assertEquals("step", passedStep.getMetainfo());

            SMTestProxy failed = findByName(featureSuite, "Fails assertion");
            assertNotNull("Expected failing scenario.\n" + diagnostics, failed);
            assertTrue("Expected failing scenario to be defect.\n" + diagnostics, failed.isDefect());
            SMTestProxy failedStep = child(child(failed, "CartHooks.openCart (around)", diagnostics),
                    "Given a cart that fails", diagnostics);
            assertTrue("Expected the failing step to be defect.\n" + diagnostics, failedStep.isDefect());
            assertEquals("intentional boom", failedStep.getErrorMessage());
            assertEquals("pickleflow://features/sample.feature:8", failedStep.getLocationUrl());

            SMTestProxy pending = findByName(featureSuite, "Marked pending");
            assertNotNull("Expected pending scenario.\n" + diagnostics, pending);
            assertTrue("Expected pending scenario to be ignored.\n" + diagnostics, pending.isIgnored());
            SMTestProxy pendingStep = child(child(pending, "CartHooks.openCart (around)", diagnostics),
                    "Given a cart that is pending", diagnostics);
            assertTrue("Expected the pending step to be ignored.\n" + diagnostics, pendingStep.isIgnored());

            SMTestProxy skipped = findByName(featureSuite, "Skipped before start");
            assertNotNull("Expected skipped scenario to be visible in test tree.\n" + diagnostics, skipped);
            assertTrue("Expected skipped scenario to be ignored.\n" + diagnostics, skipped.isIgnored());
            assertEquals("pickleflow://features/sample.feature:14", skipped.getLocationUrl());
            SMTestProxy skippedStep = child(skipped, "Given a cart with 1 item", diagnostics);
            assertTrue("Expected the step of a scenario skipped before it started directly under it, its around "
                    + "never having run, and ignored.\n" + diagnostics, skippedStep.isIgnored());

            SMTestProxy hookBroke = findByName(featureSuite, "Hook breaks after");
            assertNotNull("Expected scenario whose around fails.\n" + diagnostics, hookBroke);
            assertTrue("Expected the scenario to be defect.\n" + diagnostics, hookBroke.isDefect());
            SMTestProxy brokenHook = child(hookBroke, "CartHooks.openCart (around)", diagnostics);
            assertTrue("Expected the around to carry its own failure.\n" + diagnostics, brokenHook.isDefect());
            assertEquals("hook broke after", brokenHook.getErrorMessage());
            assertTrue("Expected the step inside the failing around to pass.\n" + diagnostics,
                    child(brokenHook, "Given a cart with 1 item", diagnostics).isPassed());

            List<SMTestProxy> failedNodes = root.getAllTests().stream()
                    .filter(node -> node.isDefect() && !node.isIgnored())
                    .toList();
            assertEquals("Expected rerunning failures to select their scenarios, an around's failure included.\n"
                    + diagnostics, List.of("features/sample.feature:7", "features/sample.feature:17"),
                    RerunTargets.of(failedNodes));

            SMTestProxy ruleSuite = findByName(featureSuite, "Quantities");
            assertNotNull("Expected 'Quantities' rule suite node.\n" + diagnostics, ruleSuite);
            assertFalse("Expected nested outline/examples children under Rule.\n" + diagnostics,
                    ruleSuite.getChildren().isEmpty());

            // a failed assertion is a failure, yellow, and anything else thrown an error, red
            assertEquals(diagnostics, RunState.FAILED, RunState.of(failedStep));
            assertEquals(diagnostics, RunState.FAILED, RunState.of(failed));
            assertEquals(diagnostics, RunState.ERROR, RunState.of(brokenHook));
            assertEquals(diagnostics, RunState.ERROR, RunState.of(hookBroke));
            PickleFlowRunLineMarkerContributor gutter = new PickleFlowRunLineMarkerContributor();
            PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons(true);
            assertSame("Expected the failed assertion's scenario yellow in the gutter.\n" + diagnostics,
                    AllIcons.RunConfigurations.TestState.Yellow2, gutterIcon(gutter, feature, "Scenario: Fails assertion"));
            assertSame("Expected the scenario whose around threw red in the gutter.\n" + diagnostics,
                    AllIcons.RunConfigurations.TestState.Red2, gutterIcon(gutter, feature, "Scenario: Hook breaks after"));
            assertSame("Expected the passing scenario green in the gutter.\n" + diagnostics,
                    AllIcons.RunConfigurations.TestState.Green2, gutterIcon(gutter, feature, "Scenario: Passes cleanly"));
            assertSame("Expected the outline's first examples row green in the gutter.\n" + diagnostics,
                    AllIcons.RunConfigurations.TestState.Green2, gutterIcon(gutter, feature, "| 1     |"));
            assertSame("Expected the outline's second examples row green in the gutter.\n" + diagnostics,
                    AllIcons.RunConfigurations.TestState.Green2, gutterIcon(gutter, feature, "| 2     |"));
            PsiElement header = feature.findElementAt(feature.getText().indexOf("| count |"));
            assertNotNull(header);
            assertNull("Expected no run icon on the examples' header row", gutter.getInfo(header));

            // the failed step is marked in its feature file, and opening it from the tree opens the line that failed
            myFixture.enableInspections(new FailedStepInspection());
            myFixture.configureFromExistingVirtualFile(feature.getVirtualFile());
            List<String> marks = myFixture.doHighlighting().stream()
                    .filter(info -> info.getDescription() != null && info.getDescription().startsWith("Step failed"))
                    .map(info -> feature.getText().substring(info.getStartOffset(), info.getEndOffset())
                            + " -> " + info.getDescription())
                    .toList();
            assertEquals(diagnostics, List.of("Given a cart that fails -> Step failed: intentional boom"), marks);
            PickleFlowConsoleProperties properties =
                    (PickleFlowConsoleProperties) outcome.console().getProperties();
            Navigatable failure = properties.getErrorNavigatable(
                    Objects.requireNonNull(failedStep.getLocation(getProject(), GlobalSearchScope.allScope(getProject()))),
                    Objects.requireNonNull(failedStep.getStacktrace()));
            assertTrue("Expected the failure to open in the step definitions.\n" + diagnostics,
                    failure instanceof OpenFileDescriptor);
            OpenFileDescriptor source = (OpenFileDescriptor) failure;
            assertEquals("CartSteps.java", source.getFile().getName());
            assertEquals("Expected the line that threw.\n" + diagnostics,
                    lineOf(GLUE_SOURCE, "throw new AssertionError(\"intentional boom\")"), source.getLine());

            // when the run ends, only what failed stays open in the tree
            JTree tree = Objects.requireNonNull(outcome.console().getResultsViewer().getTreeView());
            PlatformTestUtil.waitWhileBusy(tree);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertTrue("Expected the failing feature open.\n" + diagnostics, isExpanded(tree, featureSuite));
            assertTrue("Expected the failing scenario open.\n" + diagnostics, isExpanded(tree, failed));
            assertTrue("Expected the failing scenario's around open, showing its failed step.\n" + diagnostics,
                    isExpanded(tree, failedStep.getParent()));
            assertTrue("Expected the scenario whose around failed open.\n" + diagnostics,
                    isExpanded(tree, hookBroke));
            assertFalse("Expected the passing scenario closed.\n" + diagnostics, isExpanded(tree, passed));
            assertFalse("Expected the pending scenario closed.\n" + diagnostics, isExpanded(tree, pending));
            assertFalse("Expected the skipped scenario closed.\n" + diagnostics, isExpanded(tree, skipped));
        } finally {
            outcome.dispose();
        }
    }

    public void testLeavesAroundsOutOfTheTreeWhenTheUserHidesThem() throws Exception {
        myFixture.addFileToProject("test-java/sample/SkipMe.java", SKIP_ME_SOURCE);
        myFixture.addFileToProject("test-java/sample/SkipPolicy.java", SKIP_POLICY_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartSteps.java", GLUE_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartHooks.java", HOOKS_SOURCE);
        PsiFile feature = myFixture.addFileToProject("test-resources/features/sample.feature", FEATURE_SOURCE);
        PsiElement featureKeyword = feature.findElementAt(feature.getText().indexOf("Feature:"));
        assertNotNull(featureKeyword);
        PickleFlowRunConfiguration config = produceConfig(featureKeyword);

        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        PickleFlowTestTreeSettings.TestTreeDetail previous = settings.testTreeDetail();
        settings.showArounds(false);
        RunOutcome outcome;
        try {
            outcome = executeConfiguration(config);
        } finally {
            settings.testTreeDetail(previous);
        }
        try {
            String diagnostics = outcome.diagnostics();
            SMTestProxy featureSuite = findByName(outcome.root(), "Sample Cart");
            assertNotNull("Expected 'Sample Cart' suite.\n" + diagnostics, featureSuite);
            assertTrue("Expected no around in the tree.\n" + diagnostics, outcome.root().getAllTests().stream()
                    .noneMatch(node -> "around".equals(node.getMetainfo())));

            SMTestProxy passed = findByName(featureSuite, "Passes cleanly");
            assertNotNull("Expected passing scenario.\n" + diagnostics, passed);
            assertTrue("Expected the step directly under its scenario.\n" + diagnostics,
                    child(passed, "Given a cart with 1 item", diagnostics).isPassed());

            SMTestProxy hookBroke = findByName(featureSuite, "Hook breaks after");
            assertNotNull("Expected scenario whose around fails.\n" + diagnostics, hookBroke);
            assertTrue("Expected the scenario to carry its around's failure.\n" + diagnostics, hookBroke.isDefect());
            assertEquals("hook broke after", hookBroke.getErrorMessage());
            assertTrue("Expected the step inside the failing around to pass.\n" + diagnostics,
                    child(hookBroke, "Given a cart with 1 item", diagnostics).isPassed());
        } finally {
            outcome.dispose();
        }
    }

    @SuppressWarnings("deprecation") // Asserts SMTRunnerConsoleProperties.serviceMessageHasNewLinePrefix()
    public void testRunsSinglePassingScenarioFromGutter() throws Exception {
        myFixture.addFileToProject("test-java/sample/SkipMe.java", SKIP_ME_SOURCE);
        myFixture.addFileToProject("test-java/sample/SkipPolicy.java", SKIP_POLICY_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartSteps.java", GLUE_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartHooks.java", HOOKS_SOURCE);
        PsiFile feature = myFixture.addFileToProject("test-resources/features/sample.feature", FEATURE_SOURCE);

        PsiElement scenarioKeyword = feature.findElementAt(feature.getText().indexOf("Scenario: Passes cleanly"));
        assertNotNull(scenarioKeyword);
        PickleFlowRunConfiguration config = produceConfig(scenarioKeyword);
        RunOutcome outcome = executeConfiguration(config);
        try {
            assertEquals("Expected exit code 0.\n" + outcome.diagnostics(),
                    Integer.valueOf(0), outcome.exitCode());
            SMTRunnerConsoleProperties properties = (SMTRunnerConsoleProperties) outcome.console().getProperties();
            assertTrue("Expected serviceMessageHasNewLinePrefix=true so leading newlines do not flood console",
                    properties.serviceMessageHasNewLinePrefix());
            assertFalse("Expected HIDE_PASSED_TESTS to default to false so passing runs appear in the test tree",
                    TestConsoleProperties.HIDE_PASSED_TESTS.value(properties));
            SMTestProxy featureSuite = findByName(outcome.root(), "Sample Cart");
            assertNotNull("Expected 'Sample Cart' suite.\n" + outcome.diagnostics(), featureSuite);
            SMTestProxy passed = findByName(featureSuite, "Passes cleanly");
            assertNotNull("Expected 'Passes cleanly' scenario.\n" + outcome.diagnostics(), passed);
            assertTrue("Expected passed.\n" + outcome.diagnostics(), passed.isPassed());
            assertEquals(1, featureSuite.getChildren().size());
            assertTrue("Expected passing scenario not to be filtered out by live tree filter.\n"
                    + outcome.diagnostics(),
                    outcome.console().getResultsViewer().getTreeBuilder().getTreeStructure().getFilter()
                            .shouldAccept(passed));
        } finally {
            outcome.dispose();
        }
    }

    public void testRunsSkippedOnlyScenarioFromGutterWithoutEmptyTree() throws Exception {
        myFixture.addFileToProject("test-java/sample/SkipMe.java", SKIP_ME_SOURCE);
        myFixture.addFileToProject("test-java/sample/SkipPolicy.java", SKIP_POLICY_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartSteps.java", GLUE_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartHooks.java", HOOKS_SOURCE);
        PsiFile feature = myFixture.addFileToProject("test-resources/features/sample.feature", FEATURE_SOURCE);

        PsiElement skippedKeyword = feature.findElementAt(feature.getText().indexOf("Scenario: Skipped before start"));
        assertNotNull(skippedKeyword);
        PickleFlowRunConfiguration config = produceConfig(skippedKeyword);
        RunOutcome outcome = executeConfiguration(config);
        try {
            assertEquals("Expected exit code 0 for skipped scenario.\n" + outcome.diagnostics(),
                    Integer.valueOf(0), outcome.exitCode());
            SMTestProxy featureSuite = findByName(outcome.root(), "Sample Cart");
            assertNotNull("Expected 'Sample Cart' suite.\n" + outcome.diagnostics(), featureSuite);
            SMTestProxy skipped = findByName(featureSuite, "Skipped before start");
            assertNotNull("Expected skipped scenario in tree.\n" + outcome.diagnostics(), skipped);
            assertTrue("Expected ignored status.\n" + outcome.diagnostics(), skipped.isIgnored());
        } finally {
            outcome.dispose();
        }
    }

    public void testRunsSingleOutlineExampleRowFromGutter() throws Exception {
        myFixture.addFileToProject("test-java/sample/SkipMe.java", SKIP_ME_SOURCE);
        myFixture.addFileToProject("test-java/sample/SkipPolicy.java", SKIP_POLICY_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartSteps.java", GLUE_SOURCE);
        myFixture.addFileToProject("test-java/sample/CartHooks.java", HOOKS_SOURCE);
        PsiFile feature = myFixture.addFileToProject("test-resources/features/sample.feature", FEATURE_SOURCE);

        PsiElement rowCell = feature.findElementAt(feature.getText().indexOf("| 2     |") + 2);
        assertNotNull(rowCell);
        PickleFlowRunConfiguration config = produceConfig(rowCell);
        RunOutcome outcome = executeConfiguration(config);
        try {
            assertEquals("Expected exit code 0 for outline example row.\n" + outcome.diagnostics(),
                    Integer.valueOf(0), outcome.exitCode());
            SMTestProxy featureSuite = findByName(outcome.root(), "Sample Cart");
            assertNotNull("Expected 'Sample Cart' suite.\n" + outcome.diagnostics(), featureSuite);
            assertFalse("Expected Rule suite under feature.\n" + outcome.diagnostics(),
                    featureSuite.getChildren().isEmpty());
        } finally {
            outcome.dispose();
        }
    }

    private PickleFlowRunConfiguration produceConfig(PsiElement element) throws Exception {
        PickleFlowRunConfigurationProducer producer = new PickleFlowRunConfigurationProducer();
        var fromContext = producer.createConfigurationFromContext(new ConfigurationContext(element));
        assertNotNull("Producer should create run configuration from " + element.getText(), fromContext);
        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) fromContext.getConfiguration();
        config.checkConfiguration();
        return config;
    }

    private RunOutcome executeConfiguration(PickleFlowRunConfiguration config) throws Exception {
        Executor executor = DefaultRunExecutor.getRunExecutorInstance();
        ProgramRunner<?> runner = ProgramRunner.getRunner(executor.getId(), config);
        assertNotNull("Expected ProgramRunner for PickleFlow run configuration", runner);

        ExecutionEnvironment env = ExecutionEnvironmentBuilder.create(executor, config).build();
        PickleFlowRunProfileState state = (PickleFlowRunProfileState) config.getState(executor, env);
        ExecutionResult result = state.execute(executor, runner);
        assertTrue(result instanceof DefaultExecutionResult);
        assertTrue(result.getExecutionConsole() instanceof SMTRunnerConsoleView);

        SMTRunnerConsoleView console = (SMTRunnerConsoleView) result.getExecutionConsole();
        ProcessHandler processHandler = result.getProcessHandler();
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        processHandler.addProcessListener(new ProcessAdapter() {
            @Override
            @SuppressWarnings("rawtypes")
            public void onTextAvailable(ProcessEvent event, Key outputType) {
                if (ProcessOutputTypes.STDERR.equals(outputType)) {
                    stderr.append(event.getText());
                } else if (ProcessOutputTypes.STDOUT.equals(outputType)) {
                    stdout.append(event.getText());
                }
            }
        });

        processHandler.startNotify();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!processHandler.isProcessTerminated() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            Thread.sleep(Duration.ofMillis(25));
        }
        if (!processHandler.isProcessTerminated()) {
            Disposer.dispose(console);
            fail("Timed out waiting for PickleFlowMain process to exit.\nSTDOUT:\n" + stdout
                    + "\nSTDERR:\n" + stderr);
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();

        SMTestProxy.SMRootTestProxy root = console.getResultsViewer().getTestsRootNode();
        String diagnostics = "EXIT=" + processHandler.getExitCode()
                + "\nSTDOUT:\n" + stdout
                + "\nSTDERR:\n" + stderr
                + "\nTREE:\n" + dumpTree(root, 0);
        return new RunOutcome(console, root, processHandler.getExitCode(), diagnostics);
    }

    private record RunOutcome(
            SMTRunnerConsoleView console,
            SMTestProxy.SMRootTestProxy root,
            @Nullable Integer exitCode,
            String diagnostics) {
        void dispose() {
            Disposer.dispose(console);
        }
    }

    private static Path compileSampleFixture(Path rootDir, List<Path> runnerJars) throws IOException {
        Path srcDir = rootDir.resolve("src");
        Path resourcesDir = rootDir.resolve("resources");
        Path classesDir = rootDir.resolve("classes");
        Files.createDirectories(srcDir.resolve("sample"));
        Files.createDirectories(resourcesDir.resolve("features"));
        Files.createDirectories(classesDir);

        Path skipMeFile = srcDir.resolve("sample/SkipMe.java");
        Path skipPolicyFile = srcDir.resolve("sample/SkipPolicy.java");
        Path javaFile = srcDir.resolve("sample/CartSteps.java");
        Path hooksFile = srcDir.resolve("sample/CartHooks.java");
        Files.writeString(skipMeFile, SKIP_ME_SOURCE, StandardCharsets.UTF_8);
        Files.writeString(skipPolicyFile, SKIP_POLICY_SOURCE, StandardCharsets.UTF_8);
        Files.writeString(javaFile, GLUE_SOURCE, StandardCharsets.UTF_8);
        Files.writeString(hooksFile, HOOKS_SOURCE, StandardCharsets.UTF_8);
        Files.writeString(resourcesDir.resolve("features/sample.feature"), FEATURE_SOURCE, StandardCharsets.UTF_8);
        Files.writeString(classesDir.resolve("features/sample.feature").getParent() != null
                ? Files.createDirectories(classesDir.resolve("features")).resolve("sample.feature")
                : classesDir.resolve("sample.feature"), FEATURE_SOURCE, StandardCharsets.UTF_8);

        String jdkHome = System.getProperty("pickleflow.jdk.home", System.getProperty("java.home"));
        Path javac = Path.of(jdkHome, "bin", isWindows() ? "javac.exe" : "javac");
        assertTrue("Expected javac at " + javac, Files.isExecutable(javac));

        List<Path> indexerJars = splitPaths("pickleflow.indexer.jars");
        String classpath = joinPaths(runnerJars);
        ProcessBuilder pb = new ProcessBuilder(
                javac.toString(),
                "-proc:none",
                "-parameters",
                "-classpath", classpath,
                "-d", classesDir.toString(),
                skipMeFile.toString(),
                skipPolicyFile.toString(),
                javaFile.toString(),
                hooksFile.toString()
        );
        pb.redirectErrorStream(true);
        try {
            Process process = pb.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exit = process.waitFor();
            if (exit != 0) {
                fail("Failed compiling sample PickleFlow fixture (exit " + exit + "):\n" + output);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted compiling sample fixture", e);
        }

        // Run PickleFlow Jandex+ASM indexer via URLClassLoader (zero annotation processing)
        List<URL> urls = new ArrayList<>();
        for (Path jar : mergePaths(runnerJars, indexerJars)) {
            urls.add(jar.toUri().toURL());
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new),
                ClassLoader.getPlatformClassLoader())) {
            Class<?> indexerClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer");
            Class<?> optionsClass = loader.loadClass("io.github.pickleflow.indexer.PickleFlowIndexer$Options");
            Object options = optionsClass.getMethod("of", String.class, List.class, Path.class, List.class, List.class)
                    .invoke(null, "intellij-e2e-sample", List.of(classesDir), classesDir,
                            runnerJars, List.of(resourcesDir));
            Object result = indexerClass.getMethod("run", optionsClass).invoke(null, options);
            boolean success = (Boolean) result.getClass().getMethod("success").invoke(result);
            if (!success) {
                Object errors = result.getClass().getMethod("errors").invoke(result);
                fail("Failed indexing sample PickleFlow fixture: " + errors);
            }
        } catch (ReflectiveOperationException e) {
            throw new IOException("Failed invoking PickleFlowIndexer", e);
        }
        return classesDir;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static List<Path> splitPaths(String property) {
        String raw = System.getProperty(property, "");
        List<Path> result = new ArrayList<>();
        for (String entry : raw.split(Pattern.quote(File.pathSeparator), -1)) {
            if (!entry.isBlank()) {
                Path path = Path.of(entry);
                if (Files.isRegularFile(path)) {
                    result.add(path);
                }
            }
        }
        return result;
    }

    private static List<Path> mergePaths(List<Path> first, List<Path> second) {
        List<Path> merged = new ArrayList<>(first);
        for (Path p : second) {
            if (!merged.contains(p)) {
                merged.add(p);
            }
        }
        return merged;
    }

    private static String joinPaths(List<Path> paths) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paths.size(); i++) {
            if (i > 0) {
                sb.append(File.pathSeparatorChar);
            }
            sb.append(paths.get(i).toAbsolutePath());
        }
        return sb.toString();
    }

    /** The 0-based line of {@code source} holding {@code text}. */
    private static int lineOf(String source, String text) {
        int offset = source.indexOf(text);
        assertTrue("No " + text, offset >= 0);
        return (int) source.substring(0, offset).chars().filter(c -> c == '\n').count();
    }

    private static Icon gutterIcon(PickleFlowRunLineMarkerContributor gutter, PsiFile feature, String line) {
        int offset = feature.getText().indexOf(line);
        assertTrue("No line " + line, offset >= 0);
        PsiElement keyword = feature.findElementAt(offset);
        assertNotNull(keyword);
        RunLineMarkerContributor.Info info = gutter.getInfo(keyword);
        assertNotNull(info);
        return info.icon;
    }

    /** Whether {@code test} is an open node of {@code tree}: it is shown, and its children are. */
    private static boolean isExpanded(JTree tree, @Nullable SMTestProxy test) {
        assertNotNull(test);
        TestTreeView view = (TestTreeView) tree;
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path != null && Objects.equals(view.getSelectedTest(path), test)) {
                return tree.isExpanded(path);
            }
        }
        return false;
    }

    private static SMTestProxy child(SMTestProxy parent, String name, String diagnostics) {
        SMTestProxy child = findByName(parent, name);
        assertNotNull("Expected '" + name + "' under '" + parent.getName() + "'.\n" + diagnostics, child);
        return child;
    }

    private static @Nullable SMTestProxy findByName(SMTestProxy parent, String name) {
        for (SMTestProxy child : parent.getChildren()) {
            if (name.equals(child.getName())) {
                return child;
            }
        }
        return null;
    }

    private static String dumpTree(SMTestProxy node, int depth) {
        StringBuilder sb = new StringBuilder();
        sb.append("  ".repeat(depth))
                .append(node.getName())
                .append(" [suite=").append(node.isSuite())
                .append(", passed=").append(node.isPassed())
                .append(", defect=").append(node.isDefect())
                .append(", ignored=").append(node.isIgnored())
                .append(", url=").append(node.getLocationUrl())
                .append("]\n");
        for (SMTestProxy child : node.getChildren()) {
            sb.append(dumpTree(child, depth + 1));
        }
        return sb.toString();
    }

    private static VirtualFile createChildDir(VirtualFile parent, String name) throws IOException {
        VirtualFile existing = parent.findChild(name);
        return existing != null ? existing
                : parent.createChildDirectory(PickleFlowEndToEndExecutionIntegrationTest.class, name);
    }
}
