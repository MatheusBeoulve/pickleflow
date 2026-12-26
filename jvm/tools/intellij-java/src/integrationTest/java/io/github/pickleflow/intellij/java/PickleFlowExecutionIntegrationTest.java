package io.github.pickleflow.intellij.java;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Location;
import com.intellij.execution.ShortenCommandLine;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.impl.ConsoleViewImpl;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.execution.testframework.sm.runner.SMTRunnerEventsListener;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.icons.AllIcons;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.intellij.ui.AnimatedIcon;
import io.github.pickleflow.intellij.java.execution.PickleFlowConsoleProperties;
import io.github.pickleflow.intellij.java.execution.PickleFlowRerunFailedTestsAction;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfiguration;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfigurationProducer;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfigurationType;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunLineMarkerContributor;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunProfileState;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunSupport;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunTargetKind;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestLocator;
import org.jdom.Element;

import javax.swing.Icon;
import java.util.List;
import java.util.Map;

/**
 * Integration tests verifying PickleFlow run configuration registration, target resolution, gutter line markers,
 * source navigation, and configuration validation in IntelliJ IDEA.
 */
public class PickleFlowExecutionIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private void addPickleFlowMainStub() {
        myFixture.addClass("""
                package io.github.pickleflow.runner;
                public final class PickleFlowMain {
                    public static void main(String[] args) {}
                }
                """);
    }

    public void testResolvesFeatureRuleScenarioOutlineExamplesAndRowTargets() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/checkout.feature", """
                @smoke
                Feature: Checkout

                  @fast
                  Scenario: Buy item
                    Given a cart

                  Rule: Discounts
                    Scenario Outline: Apply coupon
                      When I apply <code>
                      Examples:
                        | code |
                        | SAVE |
                """);

        // Tag line resolves to the Feature keyword line (line 2)
        PsiElement featureTag = feature.findElementAt(feature.getText().indexOf("@smoke"));
        assertNotNull(featureTag);
        PickleFlowRunSupport.ResolvedTarget featureTarget = PickleFlowRunSupport.resolveTarget(featureTag);
        assertNotNull(featureTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, featureTarget.kind());
        assertEquals("features/checkout.feature", featureTarget.resourcePath());
        assertEquals(2, featureTarget.line());

        // Step inside Scenario resolves to the Scenario keyword line (line 5)
        PsiElement step = feature.findElementAt(feature.getText().indexOf("Given a cart"));
        assertNotNull(step);
        PickleFlowRunSupport.ResolvedTarget scenarioTarget = PickleFlowRunSupport.resolveTarget(step);
        assertNotNull(scenarioTarget);
        assertEquals(5, scenarioTarget.line());

        // Data row inside Examples resolves to the row line (line 13)
        PsiElement dataRow = feature.findElementAt(feature.getText().indexOf("SAVE"));
        assertNotNull(dataRow);
        PickleFlowRunSupport.ResolvedTarget rowTarget = PickleFlowRunSupport.resolveTarget(dataRow);
        assertNotNull(rowTarget);
        assertEquals(13, rowTarget.line());

        // Header row is not an executable data row — resolves to Examples keyword line (line 11)
        PsiElement headerRow = feature.findElementAt(feature.getText().indexOf("code |"));
        assertNotNull(headerRow);
        PickleFlowRunSupport.ResolvedTarget headerTarget = PickleFlowRunSupport.resolveTarget(headerRow);
        assertNotNull(headerTarget);
        assertEquals(11, headerTarget.line());
    }

    public void testGutterShowsTheScenarioRunningThenHowItFinished() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/live.feature", """
                Feature: Live

                  Scenario: Fails an assertion
                    Given an item

                  Scenario: Throws
                    Given an item

                  Scenario: Stopped
                    Given an item
                """);
        PickleFlowRunLineMarkerContributor contributor = new PickleFlowRunLineMarkerContributor();
        PsiElement failing = keyword(feature, "Scenario: Fails");
        PsiElement throwing = keyword(feature, "Scenario: Throws");
        PsiElement stopped = keyword(feature, "Scenario: Stopped");
        assertSame(AllIcons.RunConfigurations.TestState.Run, icon(contributor, failing));
        assertSame("Expected a feature's run icon doubled, as it holds scenarios",
                AllIcons.RunConfigurations.TestState.Run_run, icon(contributor, keyword(feature, "Feature:")));

        SMTRunnerEventsListener events = getProject().getMessageBus().syncPublisher(SMTRunnerEventsListener.TEST_STATUS);
        SMTestProxy.SMRootTestProxy root = new SMTestProxy.SMRootTestProxy();
        SMTestProxy failed = scenario(root, "Fails an assertion", 3);
        SMTestProxy error = scenario(root, "Throws", 6);
        SMTestProxy running = scenario(root, "Stopped", 9);
        events.onTestingStarted(root);
        for (SMTestProxy scenario : List.of(failed, error, running)) {
            scenario.setStarted();
            events.onTestStarted(scenario);
        }
        assertSame("Expected the scenario running", AnimatedIcon.Default.INSTANCE, icon(contributor, failing));

        failed.setTestFailed("expected 1", "java.lang.AssertionError: expected 1\n\tat sample.A.b(A.java:1)", false);
        events.onTestFinished(failed);
        error.setTestFailed("boom", "java.lang.IllegalStateException: boom\n\tat sample.A.b(A.java:1)", true);
        events.onTestFinished(error);
        assertSame("Expected a failed assertion yellow", AllIcons.RunConfigurations.TestState.Yellow2,
                icon(contributor, failing));
        assertSame("Expected an error red", AllIcons.RunConfigurations.TestState.Red2, icon(contributor, throwing));
        assertSame(AnimatedIcon.Default.INSTANCE, icon(contributor, stopped));

        events.onTestingFinished(root);
        assertSame("Expected a scenario the run never finished to show no state",
                AllIcons.RunConfigurations.TestState.Run, icon(contributor, stopped));
        assertSame(AllIcons.RunConfigurations.TestState.Yellow2, icon(contributor, failing));
    }

    private static PsiElement keyword(PsiFile feature, String line) {
        PsiElement keyword = feature.findElementAt(feature.getText().indexOf(line));
        assertNotNull(keyword);
        return keyword;
    }

    private static Icon icon(PickleFlowRunLineMarkerContributor contributor, PsiElement keyword) {
        RunLineMarkerContributor.Info info = contributor.getInfo(keyword);
        assertNotNull(info);
        return info.icon;
    }

    private static SMTestProxy scenario(SMTestProxy root, String name, int line) {
        SMTestProxy scenario = new SMTestProxy(name, false, "pickleflow://features/live.feature:" + line);
        root.addChild(scenario);
        return scenario;
    }

    public void testLineMarkerProducerLocatorAndValidation() throws Exception {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/cart.feature", """
                Feature: Cart

                  Scenario: Add
                    Given an item
                """);

        PsiElement scenarioKeyword = feature.findElementAt(feature.getText().indexOf("Scenario:"));
        assertNotNull(scenarioKeyword);
        assertTrue(PickleFlowRunSupport.isRunnableKeywordToken(scenarioKeyword));

        PickleFlowRunLineMarkerContributor contributor = new PickleFlowRunLineMarkerContributor();
        assertNotNull(contributor.getInfo(scenarioKeyword));

        PickleFlowRunConfigurationType type = PickleFlowRunConfigurationType.getInstance();
        assertNotNull(type);
        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());

        PickleFlowRunConfigurationProducer producer = new PickleFlowRunConfigurationProducer();
        ConfigurationContext context = new ConfigurationContext(scenarioKeyword);
        assertNotNull(producer.findOrCreateConfigurationFromContext(context));

        // Source locator navigates pickleflow://features/cart.feature:3 back to the editable file
        @SuppressWarnings("rawtypes")
        List<Location> locations = PickleFlowTestLocator.INSTANCE.getLocation(
                PickleFlowRunSupport.LOCATION_PROTOCOL,
                "features/cart.feature:3",
                getProject(),
                GlobalSearchScope.allScope(getProject()));
        assertEquals(1, locations.size());
        assertEquals(feature, locations.get(0).getPsiElement().getContainingFile());

        // Validation catches invalid query syntax
        config.setModule(getModule());
        config.setTargetKind(PickleFlowRunTargetKind.QUERY);
        config.setQuery("(((");
        try {
            config.checkConfiguration();
            fail("Expected RuntimeConfigurationError for invalid query");
        } catch (RuntimeConfigurationError expected) {
            assertTrue(expected.getMessageHtml().toString().contains("Invalid query expression"));
        }

        config.setQuery("@smoke");
        config.checkConfiguration();
    }

    public void testPersistsEnvironmentVariablesAcrossExternalization() {
        PickleFlowRunConfigurationType type = PickleFlowRunConfigurationType.getInstance();
        PickleFlowRunConfiguration source = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());
        source.setModule(getModule());
        source.setTargetKind(PickleFlowRunTargetKind.FEATURE_FILE);
        source.setTargetPath("features/cart.feature");
        source.setEnvs(Map.of("API_TOKEN", "secret", "MODE", "ci"));

        Element element = new Element("configuration");
        source.writeExternal(element);

        PickleFlowRunConfiguration restored = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());
        restored.readExternal(element);

        assertEquals(Map.of("API_TOKEN", "secret", "MODE", "ci"), restored.getEnvs());
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, restored.getTargetKind());
        assertEquals("features/cart.feature", restored.getTargetPath());
    }

    public void testPersistsAllFieldsAndRecoversFromInvalidExternalEnums() {
        PickleFlowRunConfigurationType type = PickleFlowRunConfigurationType.getInstance();
        PickleFlowRunConfiguration source = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());
        source.setModule(getModule());
        source.setTargetKind(PickleFlowRunTargetKind.LINE);
        source.setTargetPath("features/checkout.feature");
        source.setLineNumber(17);
        source.setQuery("@smoke");
        source.setParallelism(4);
        source.setVMParameters("-Xmx512m");
        source.setProgramParameters("--set a=b");
        source.setWorkingDirectory("/tmp/work");
        source.setPassParentEnvs(false);
        source.setAlternativeJrePath("/opt/jdk");
        source.setAlternativeJrePathEnabled(true);
        source.setShortenCommandLine(ShortenCommandLine.MANIFEST);
        source.setEnvs(Map.of("FOO", "bar"));

        Element element = new Element("configuration");
        source.writeExternal(element);

        PickleFlowRunConfiguration restored = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());
        restored.readExternal(element);

        assertEquals(PickleFlowRunTargetKind.LINE, restored.getTargetKind());
        assertEquals("features/checkout.feature", restored.getTargetPath());
        assertEquals(17, restored.getLineNumber());
        assertEquals("@smoke", restored.getQuery());
        assertEquals(4, restored.getParallelism());
        assertEquals("-Xmx512m", restored.getVMParameters());
        assertEquals("--set a=b", restored.getProgramParameters());
        assertEquals("/tmp/work", restored.getWorkingDirectory());
        assertFalse(restored.isPassParentEnvs());
        assertEquals("/opt/jdk", restored.getAlternativeJrePath());
        assertTrue(restored.isAlternativeJrePathEnabled());
        assertEquals(ShortenCommandLine.MANIFEST, restored.getShortenCommandLine());
        assertEquals(Map.of("FOO", "bar"), restored.getEnvs());

        // Invalid enum values recover safely.
        Element corrupted = new Element("configuration");
        corrupted.addContent(new Element("option").setAttribute("name", "PICKLEFLOW_TARGET_KIND")
                .setAttribute("value", "NO_SUCH_KIND"));
        corrupted.addContent(new Element("option").setAttribute("name", "PICKLEFLOW_SHORTEN_CMD")
                .setAttribute("value", "NO_SUCH_MODE"));
        corrupted.addContent(new Element("option").setAttribute("name", "PICKLEFLOW_LINE_NUMBER")
                .setAttribute("value", "NaN"));
        restored.readExternal(corrupted);
        assertEquals(PickleFlowRunTargetKind.ALL, restored.getTargetKind());
        assertNull(restored.getShortenCommandLine());
        assertEquals(0, restored.getLineNumber());
    }

    public void testValidatesAllConfigurationErrorsAndSuggestedNames() {
        PickleFlowRunConfigurationType type = PickleFlowRunConfigurationType.getInstance();
        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) type.getConfigurationFactories()[0]
                .createTemplateConfiguration(getProject());

        assertError(config, "No module selected");

        config.setModule(getModule());
        assertError(config, "PickleFlowMain");

        addPickleFlowMainStub();

        config.setTargetKind(PickleFlowRunTargetKind.ALL);
        assertEquals("All PickleFlow Features", config.suggestedName());
        assertDoesNotThrow(config::checkConfiguration);

        config.setTargetKind(PickleFlowRunTargetKind.DIRECTORY);
        config.setTargetPath("");
        assertEquals("PickleFlow Directory", config.suggestedName());
        assertError(config, "Target resource path must not be blank");
        config.setTargetPath("features");
        assertEquals("features", config.suggestedName());

        config.setTargetKind(PickleFlowRunTargetKind.FEATURE_FILE);
        config.setTargetPath("");
        assertEquals("PickleFlow Feature", config.suggestedName());
        assertError(config, "Target resource path must not be blank");
        config.setTargetPath("features/a.feature");
        assertEquals("features/a.feature", config.suggestedName());

        config.setTargetKind(PickleFlowRunTargetKind.LINE);
        config.setTargetPath("features/a.feature");
        config.setLineNumber(0);
        assertEquals("features/a.feature:0", config.suggestedName());
        assertError(config, "Line number must be greater than 0");
        config.setLineNumber(5);
        assertEquals("features/a.feature:5", config.suggestedName());

        config.setTargetKind(PickleFlowRunTargetKind.QUERY);
        config.setQuery("");
        assertEquals("PickleFlow Query", config.suggestedName());
        assertError(config, "Query expression must not be blank");
        config.setQuery("@smoke");
        assertEquals("Query: @smoke", config.suggestedName());

        config.setParallelism(-1);
        assertError(config, "Parallelism must not be negative");
    }

    public void testProducerDirectoryMatchingLocatorConsolePropertiesAndMissingModuleState() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("suite/nested/login.feature", """
                Feature: Login
                  Scenario: Sign in
                    Given a user
                """);
        PsiFile textOnly = myFixture.addFileToProject("empty-dir/readme.txt", "no features here");

        VirtualFile suiteDir = feature.getVirtualFile().getParent().getParent();
        VirtualFile emptyDir = textOnly.getVirtualFile().getParent();
        assertTrue(PickleFlowRunSupport.containsFeatureFile(suiteDir));
        assertFalse(PickleFlowRunSupport.containsFeatureFile(emptyDir));
        assertFalse(PickleFlowRunSupport.containsFeatureFile(feature.getVirtualFile()));

        PsiDirectory suitePsiDir = PsiManager.getInstance(getProject()).findDirectory(suiteDir);
        PsiDirectory emptyPsiDir = PsiManager.getInstance(getProject()).findDirectory(emptyDir);
        assertNotNull(suitePsiDir);
        assertNotNull(emptyPsiDir);

        PickleFlowRunConfigurationProducer producer = new PickleFlowRunConfigurationProducer();
        assertNull(producer.createConfigurationFromContext(new ConfigurationContext(emptyPsiDir)));

        var producedFromDir = producer.createConfigurationFromContext(new ConfigurationContext(suitePsiDir));
        assertNotNull(producedFromDir);
        PickleFlowRunConfiguration dirConfig = (PickleFlowRunConfiguration) producedFromDir.getConfiguration();
        assertEquals(PickleFlowRunTargetKind.DIRECTORY, dirConfig.getTargetKind());
        assertEquals("suite", dirConfig.getTargetPath());
        assertTrue(producer.isConfigurationFromContext(dirConfig, new ConfigurationContext(suitePsiDir)));
        assertFalse(producer.isConfigurationFromContext(dirConfig, new ConfigurationContext(feature)));

        // Whole-file lookup without line number and unknown protocol / missing file.
        @SuppressWarnings("rawtypes")
        List<Location> wholeFile = PickleFlowTestLocator.INSTANCE.getLocation(
                PickleFlowRunSupport.LOCATION_PROTOCOL,
                "suite/nested/login.feature",
                getProject(),
                GlobalSearchScope.allScope(getProject()));
        assertEquals(1, wholeFile.size());
        assertEquals(feature, wholeFile.get(0).getPsiElement().getContainingFile());

        assertTrue(PickleFlowTestLocator.INSTANCE.getLocation(
                "other", "suite/nested/login.feature:2", getProject(), GlobalSearchScope.allScope(getProject()))
                .isEmpty());
        assertTrue(PickleFlowTestLocator.INSTANCE.getLocation(
                PickleFlowRunSupport.LOCATION_PROTOCOL, "suite/missing.feature:1",
                getProject(), GlobalSearchScope.allScope(getProject())).isEmpty());

        assertEquals("pickleflow://suite/nested/login.feature:2",
                PickleFlowRunSupport.testStateUrl("suite/nested/login.feature", 2));
        assertEquals("pickleflow://suite/nested/login.feature",
                PickleFlowRunSupport.testStateUrl("suite/nested/login.feature", 0));

        // Console properties expose locator and rerun action.
        PickleFlowConsoleProperties properties = new PickleFlowConsoleProperties(
                dirConfig, DefaultRunExecutor.getRunExecutorInstance());
        assertSame(PickleFlowTestLocator.INSTANCE, properties.getTestLocator());
        ConsoleViewImpl console = new ConsoleViewImpl(getProject(), true);
        try {
            assertTrue(properties.createRerunFailedTestsAction(console)
                    instanceof PickleFlowRerunFailedTestsAction);
        } finally {
            Disposer.dispose(console);
        }

        // Missing module fails loudly with ExecutionException.
        PickleFlowRunConfiguration noModuleConfig = (PickleFlowRunConfiguration) PickleFlowRunConfigurationType
                .getInstance().getConfigurationFactories()[0].createTemplateConfiguration(getProject());
        ExecutionEnvironment env = ExecutionEnvironmentBuilder
                .create(DefaultRunExecutor.getRunExecutorInstance(), noModuleConfig)
                .build();
        PickleFlowRunProfileState state = new PickleFlowRunProfileState(env, noModuleConfig);
        try {
            state.getJavaParameters();
            fail("Expected ExecutionException when no module is configured");
        } catch (ExecutionException expected) {
            assertTrue(expected.getMessage().contains("No module configured"));
        }
    }

    private static void assertError(PickleFlowRunConfiguration config, String expectedSubstring) {
        try {
            config.checkConfiguration();
            fail("Expected RuntimeConfigurationError containing: " + expectedSubstring);
        } catch (Exception expected) {
            assertTrue("Expected RuntimeConfigurationError, got: " + expected,
                    expected instanceof RuntimeConfigurationError);
            assertTrue("Expected '" + expected.getMessage() + "' to contain '" + expectedSubstring + "'",
                    expected.getMessage().contains(expectedSubstring));
        }
    }

    private static void assertDoesNotThrow(ThrowingRunnable runnable) {
        try {
            runnable.run();
        } catch (Exception e) {
            fail("Unexpected exception: " + e.getMessage());
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
