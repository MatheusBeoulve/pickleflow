package io.github.pickleflow.intellij.java;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Location;
import com.intellij.execution.ShortenCommandLine;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.impl.ConsoleViewImpl;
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
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeSettings;
import org.jdom.Element;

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

        // Tag line resolves to the whole Feature file (stateLine keeps the keyword line 2)
        PsiElement featureTag = feature.findElementAt(feature.getText().indexOf("@smoke"));
        assertNotNull(featureTag);
        PickleFlowRunSupport.ResolvedTarget featureTarget = PickleFlowRunSupport.resolveTarget(featureTag);
        assertNotNull(featureTarget);
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, featureTarget.kind());
        assertEquals("features/checkout.feature", featureTarget.resourcePath());
        assertEquals(0, featureTarget.line());
        assertEquals("", featureTarget.query());
        assertEquals(2, featureTarget.stateLine());
        assertEquals("Checkout", featureTarget.displayName());

        // Step inside unique Scenario resolves to FEATURE_FILE + scenario query (stateLine keeps line 5)
        PsiElement step = feature.findElementAt(feature.getText().indexOf("Given a cart"));
        assertNotNull(step);
        PickleFlowRunSupport.ResolvedTarget scenarioTarget = PickleFlowRunSupport.resolveTarget(step);
        assertNotNull(scenarioTarget);
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, scenarioTarget.kind());
        assertEquals(0, scenarioTarget.line());
        assertEquals("scenario:\"Buy item\"", scenarioTarget.query());
        assertEquals(5, scenarioTarget.stateLine());
        assertEquals("Buy item", scenarioTarget.displayName());

        // Rule keyword resolves to FEATURE_FILE + rule query (stateLine keeps line 8)
        PsiElement ruleKeyword = feature.findElementAt(feature.getText().indexOf("Rule:"));
        assertNotNull(ruleKeyword);
        PickleFlowRunSupport.ResolvedTarget ruleTarget = PickleFlowRunSupport.resolveTarget(ruleKeyword);
        assertNotNull(ruleTarget);
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, ruleTarget.kind());
        assertEquals(0, ruleTarget.line());
        assertEquals("rule:Discounts", ruleTarget.query());
        assertEquals(8, ruleTarget.stateLine());
        assertEquals("Discounts", ruleTarget.displayName());

        // Unique Scenario Outline without placeholders resolves to FEATURE_FILE + scenario query
        PsiElement outlineKeyword = feature.findElementAt(feature.getText().indexOf("Scenario Outline:"));
        assertNotNull(outlineKeyword);
        PickleFlowRunSupport.ResolvedTarget outlineTarget = PickleFlowRunSupport.resolveTarget(outlineKeyword);
        assertNotNull(outlineTarget);
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, outlineTarget.kind());
        assertEquals(0, outlineTarget.line());
        assertEquals("scenario:\"Apply coupon\"", outlineTarget.query());
        assertEquals(9, outlineTarget.stateLine());
        assertEquals("Apply coupon", outlineTarget.displayName());

        // Data row inside Examples keeps LINE targeting (line 13)
        PsiElement dataRow = feature.findElementAt(feature.getText().indexOf("SAVE"));
        assertNotNull(dataRow);
        PickleFlowRunSupport.ResolvedTarget rowTarget = PickleFlowRunSupport.resolveTarget(dataRow);
        assertNotNull(rowTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, rowTarget.kind());
        assertEquals(13, rowTarget.line());
        assertEquals(13, rowTarget.stateLine());
        assertEquals("", rowTarget.query());

        // Header row is not an executable data row — resolves to Examples keyword line (line 11)
        PsiElement headerRow = feature.findElementAt(feature.getText().indexOf("code |"));
        assertNotNull(headerRow);
        PickleFlowRunSupport.ResolvedTarget headerTarget = PickleFlowRunSupport.resolveTarget(headerRow);
        assertNotNull(headerTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, headerTarget.kind());
        assertEquals(11, headerTarget.line());
        assertEquals(11, headerTarget.stateLine());
        assertEquals("", headerTarget.query());
    }

    public void testFallsBackToLineWhenQueryIsAmbiguousOrUnsafe() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/edge.feature", """
                Feature: Edge Cases

                  Scenario: Add
                    Given a thing

                  Scenario: Add item
                    Given another thing

                  Scenario: Price check?
                    Given a price

                  Scenario Outline: Buy <count> items
                    Given <count> items
                    Examples:
                      | count |
                      | 1     |

                  Rule: Alpha
                    Scenario: Shared
                      Given alpha

                  Rule: Beta
                    Scenario: Shared
                      Given beta
                """);

        // Substring collision ("Add" matches "Add item") falls back to LINE
        PsiElement addKeyword = feature.findElementAt(feature.getText().indexOf("Scenario: Add\n"));
        assertNotNull(addKeyword);
        PickleFlowRunSupport.ResolvedTarget addTarget = PickleFlowRunSupport.resolveTarget(addKeyword);
        assertNotNull(addTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, addTarget.kind());
        assertEquals(3, addTarget.line());
        assertEquals("", addTarget.query());
        assertEquals("Add", addTarget.displayName());

        // Glob character '?' falls back to LINE
        PsiElement globKeyword = feature.findElementAt(feature.getText().indexOf("Scenario: Price check?"));
        assertNotNull(globKeyword);
        PickleFlowRunSupport.ResolvedTarget globTarget = PickleFlowRunSupport.resolveTarget(globKeyword);
        assertNotNull(globTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, globTarget.kind());
        assertEquals("", globTarget.query());
        assertEquals("Price check?", globTarget.displayName());

        // Outline title with <placeholder> falls back to LINE
        PsiElement outlineKeyword = feature.findElementAt(feature.getText().indexOf("Scenario Outline: Buy <count>"));
        assertNotNull(outlineKeyword);
        PickleFlowRunSupport.ResolvedTarget outlineTarget = PickleFlowRunSupport.resolveTarget(outlineKeyword);
        assertNotNull(outlineTarget);
        assertEquals(PickleFlowRunTargetKind.LINE, outlineTarget.kind());
        assertEquals("", outlineTarget.query());
        assertEquals("Buy <count> items", outlineTarget.displayName());

        // Duplicate scenario name inside distinct Rules is disambiguated with rule + scenario query
        PsiElement sharedAlpha = feature.findElementAt(feature.getText().indexOf("Scenario: Shared\n      Given alpha"));
        assertNotNull(sharedAlpha);
        PickleFlowRunSupport.ResolvedTarget sharedTarget = PickleFlowRunSupport.resolveTarget(sharedAlpha);
        assertNotNull(sharedTarget);
        assertEquals(PickleFlowRunTargetKind.FEATURE_FILE, sharedTarget.kind());
        assertEquals(0, sharedTarget.line());
        assertEquals("rule:Alpha and scenario:Shared", sharedTarget.query());
        assertEquals("Shared", sharedTarget.displayName());
    }

    public void testQueryTargetsMatchTheScenarioNamesOfARun() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/names.feature", """
                Feature: Run names

                  Scenario: Buy <n> books
                    Given <n> books
                    Examples:
                      | n |
                      | 2 |

                  Scenario: Gift wrap
                    Given wrapping for <n>
                    Examples:
                      | n |
                      | 1 |

                  Scenario: Pay by card
                    Given a card

                  Scenario Outline: Pay by <method> today
                    Given paying by <method>
                    Examples:
                      | method |
                      | card   |
                      | cash   |

                  Scenario: Pay by voucher
                    Given a voucher

                  Scenario: sign-in
                    Given a login

                  Scenario: Sign in flow
                    Given a login flow

                  Rule: gift-cards
                    Scenario: Redeem
                      Given a gift card

                  Rule: Gift cards legacy
                    Scenario: Expire
                      Given an old gift card
                """);

        // A Scenario with Examples is an outline too: its rows fill in the name, so the name selects nothing
        ResolvedTargetAssert.at(feature, "Scenario: Buy <n> books").isLine("Buy <n> books");

        // Its name without placeholders names each of its rows
        ResolvedTargetAssert.at(feature, "Scenario: Gift wrap").isQuery("scenario:\"Gift wrap\"");

        // An outline row filled in as "Pay by card today" is selected by "Pay by card" too
        ResolvedTargetAssert.at(feature, "Scenario: Pay by card").isLine("Pay by card");

        // Filled-in rows that do not contain the name leave it unique
        ResolvedTargetAssert.at(feature, "Scenario: Pay by voucher").isQuery("scenario:\"Pay by voucher\"");

        // "sign-in" is the slug id of "Sign in flow" too ("sign-in-flow"), which queries also match
        ResolvedTargetAssert.at(feature, "Scenario: sign-in").isLine("sign-in");
        ResolvedTargetAssert.at(feature, "Rule: gift-cards").isLine("gift-cards");
        ResolvedTargetAssert.at(feature, "Rule: Gift cards legacy").isQuery("rule:\"Gift cards legacy\"");
    }

    /** Resolves the run target at the start of a text in a feature file and checks it. */
    private record ResolvedTargetAssert(PickleFlowRunSupport.ResolvedTarget target) {

        static ResolvedTargetAssert at(PsiFile feature, String text) {
            int offset = feature.getText().indexOf(text);
            assertTrue("missing: " + text, offset >= 0);
            PsiElement element = feature.findElementAt(offset);
            assertNotNull(element);
            PickleFlowRunSupport.ResolvedTarget target = PickleFlowRunSupport.resolveTarget(element);
            assertNotNull(text, target);
            return new ResolvedTargetAssert(target);
        }

        void isLine(String displayName) {
            assertEquals(displayName, PickleFlowRunTargetKind.LINE, target.kind());
            assertEquals(displayName, "", target.query());
            assertEquals(target.stateLine(), target.line());
            assertEquals(displayName, target.displayName());
        }

        void isQuery(String query) {
            assertEquals(query, PickleFlowRunTargetKind.FEATURE_FILE, target.kind());
            assertEquals(0, target.line());
            assertEquals(query, target.query());
        }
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

    public void testExamplesRunIconsFollowTheSettings() {
        addPickleFlowMainStub();
        PsiFile feature = myFixture.addFileToProject("features/outline.feature", """
                Feature: Outline

                  Scenario Outline: Add
                    Given <n> items

                    Examples:
                      | n |
                      | 1 |
                """);
        String text = feature.getText();
        PsiElement outline = feature.findElementAt(text.indexOf("Scenario Outline:"));
        PsiElement examples = feature.findElementAt(text.indexOf("Examples:"));
        PsiElement row = feature.findElementAt(text.indexOf("| 1 |"));
        assertNotNull(outline);
        assertNotNull(examples);
        assertNotNull(row);
        PickleFlowRunLineMarkerContributor contributor = new PickleFlowRunLineMarkerContributor();
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        try {
            // off by default: only the outline keeps its icon
            assertNull(contributor.getInfo(examples));
            assertNull(contributor.getInfo(row));
            assertNotNull(contributor.getInfo(outline));

            settings.examplesRowRunIcons(true);
            assertNull(contributor.getInfo(examples));
            assertNotNull(contributor.getInfo(row));

            settings.examplesRunIcon(true);
            assertNotNull(contributor.getInfo(examples));
            assertNotNull(contributor.getInfo(row));

            settings.examplesRowRunIcons(false);
            assertNotNull(contributor.getInfo(examples));
            assertNull(contributor.getInfo(row));
        } finally {
            settings.examplesRunIcon(false);
            settings.examplesRowRunIcons(false);
        }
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
