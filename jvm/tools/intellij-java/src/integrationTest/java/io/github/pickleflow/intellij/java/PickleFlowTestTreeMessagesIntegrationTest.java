package io.github.pickleflow.intellij.java;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.execution.process.NopProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.intellij.ui.AnimatedIcon;
import io.github.pickleflow.intellij.java.execution.PickleFlowConsoleProperties;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfiguration;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfigurationType;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunLineMarkerContributor;
import io.github.pickleflow.intellij.java.execution.RunState;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The test tree and the gutter as a PickleFlow run's TeamCity messages build them, the messages written as the reporter
 * writes them into a console as a process would.
 */
public class PickleFlowTestTreeMessagesIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    /**
     * The feature file a test runs, its own: the light project and the states of its runs outlive a test.
     */
    private String featureFile = "live.feature";

    public void testAScenarioThatPassedOnRetryPasses() throws ExecutionException {
        Run run = start();
        try {
            run.write(
                    "##teamcity[testSuiteStarted nodeId='retry.feature:3' parentNodeId='0' name='Flaky' "
                            + "locationHint='pickleflow://retry.feature:3' metainfo='scenario']",
                    "##teamcity[testStarted nodeId='retry.feature:4' parentNodeId='retry.feature:3' "
                            + "name='Given a flaky service' captureStandardOutput='false' "
                            + "locationHint='pickleflow://retry.feature:4' metainfo='step']",
                    "##teamcity[testStdErr nodeId='retry.feature:4' "
                            + "out='Retried after: flaked|njava.lang.AssertionError: flaked|n']",
                    "##teamcity[testFinished nodeId='retry.feature:4' parentNodeId='retry.feature:3' "
                            + "name='Given a flaky service' duration='1']",
                    "##teamcity[testSuiteStarted nodeId='retry.feature:3#attempt2' parentNodeId='retry.feature:3' "
                            + "name='Attempt 2' metainfo='attempt']",
                    "##teamcity[testStarted nodeId='retry.feature:4#2' parentNodeId='retry.feature:3#attempt2' "
                            + "name='Given a flaky service' captureStandardOutput='false' "
                            + "locationHint='pickleflow://retry.feature:4' metainfo='step']",
                    "##teamcity[testFinished nodeId='retry.feature:4#2' parentNodeId='retry.feature:3#attempt2' "
                            + "name='Given a flaky service' duration='1']",
                    "##teamcity[testSuiteFinished nodeId='retry.feature:3#attempt2' parentNodeId='retry.feature:3' "
                            + "name='Attempt 2']",
                    "##teamcity[testSuiteFinished nodeId='retry.feature:3' parentNodeId='0' name='Flaky' "
                            + "duration='2']");
            run.end();
            SMTestProxy scenario = only(run.root().getChildren(), "Flaky");
            assertEquals(dump(scenario), RunState.PASSED, RunState.of(scenario));
            assertEquals("Expected the retried attempt's step to finish, its failure in its output.\n" + dump(scenario),
                    RunState.PASSED, RunState.of(scenario.getChildren().get(0)));
        } finally {
            run.dispose();
        }
    }

    public void testGutterShowsTheScenarioRunningThenHowItFinished() throws ExecutionException {
        runLiveFeature();
    }

    public void testGutterShowsNoStateOnALineEditedSinceItRan() throws ExecutionException {
        PsiFile feature = runLiveFeature();
        Document document = Objects.requireNonNull(
                PsiDocumentManager.getInstance(getProject()).getDocument(feature));
        int above = document.getLineStartOffset(2);

        // the scenarios move down a line, onto lines where their steps ran
        edit(document, () -> document.insertString(above, "  # moved\n"));
        assertSame("Expected the moved scenario to show no state, not its step's",
                AllIcons.RunConfigurations.TestState.Run, icon(keyword(feature, "Scenario: Fails")));
        assertSame(AllIcons.RunConfigurations.TestState.Run, icon(keyword(feature, "Scenario: Throws")));

        edit(document, () -> document.deleteString(above, above + "  # moved\n".length()));
        assertSame("Expected the state back with the line as it ran",
                AllIcons.RunConfigurations.TestState.Yellow2, icon(keyword(feature, "Scenario: Fails")));
        assertSame(AllIcons.RunConfigurations.TestState.Red2, icon(keyword(feature, "Scenario: Throws")));
    }

    /**
     * Runs a feature of a scenario failing an assertion, one throwing, and one the run is stopped in, checking the
     * gutter as it goes, and returns the feature.
     */
    private PsiFile runLiveFeature() throws ExecutionException {
        myFixture.addClass("""
                package io.github.pickleflow.runner;
                public final class PickleFlowMain {
                    public static void main(String[] args) {}
                }
                """);
        featureFile = getTestName(true) + ".feature";
        PsiFile feature = myFixture.addFileToProject("features/" + featureFile, """
                Feature: Live

                  Scenario: Fails an assertion
                    Given an item

                  Scenario: Throws
                    Given an item

                  Scenario: Stopped
                    Given an item
                """);
        PsiElement failing = keyword(feature, "Scenario: Fails");
        PsiElement throwing = keyword(feature, "Scenario: Throws");
        PsiElement stopped = keyword(feature, "Scenario: Stopped");
        assertSame(AllIcons.RunConfigurations.TestState.Run, icon(failing));
        assertSame("Expected a feature's run icon doubled, as it holds scenarios",
                AllIcons.RunConfigurations.TestState.Run_run, icon(keyword(feature, "Feature:")));

        Run run = start();
        try {
            run.write(suiteStarted("live.feature:1", "0", "Live", 1),
                    suiteStarted("live.feature:3", "live.feature:1", "Fails an assertion", 3),
                    stepStarted("live.feature:4", "live.feature:3", 4));
            awaitIcon("Expected the scenario running", AnimatedIcon.Default.INSTANCE, failing);

            run.write(stepFailed("live.feature:4", "expected 1", "java.lang.AssertionError: expected 1"),
                    stepFinished("live.feature:4"),
                    suiteFinished("live.feature:3", "Fails an assertion"),
                    suiteStarted("live.feature:6", "live.feature:1", "Throws", 6),
                    stepStarted("live.feature:7", "live.feature:6", 7),
                    stepFailed("live.feature:7", "boom", "java.lang.IllegalStateException: boom"),
                    stepFinished("live.feature:7"),
                    suiteFinished("live.feature:6", "Throws"),
                    suiteStarted("live.feature:9", "live.feature:1", "Stopped", 9),
                    stepStarted("live.feature:10", "live.feature:9", 10));
            awaitIcon("Expected a failed assertion yellow", AllIcons.RunConfigurations.TestState.Yellow2, failing);
            awaitIcon("Expected an error red", AllIcons.RunConfigurations.TestState.Red2, throwing);
            awaitIcon("Expected the last scenario running", AnimatedIcon.Default.INSTANCE, stopped);

            run.end();
            awaitIcon("Expected a scenario the run never finished to show no state",
                    AllIcons.RunConfigurations.TestState.Run, stopped);
            assertSame(AllIcons.RunConfigurations.TestState.Yellow2, icon(failing));
        } finally {
            run.dispose();
        }
        return feature;
    }

    private void edit(Document document, Runnable change) {
        WriteCommandAction.runWriteCommandAction(getProject(), change);
        PsiDocumentManager.getInstance(getProject()).commitDocument(document);
    }

    private String suiteStarted(String id, String parent, String name, int line) {
        return "##teamcity[testSuiteStarted nodeId='" + id + "' parentNodeId='" + parent + "' name='" + name
                + "' locationHint='pickleflow://features/" + featureFile + ":" + line + "']";
    }

    private String suiteFinished(String id, String name) {
        return "##teamcity[testSuiteFinished nodeId='" + id + "' name='" + name + "']";
    }

    private String stepStarted(String id, String parent, int line) {
        return "##teamcity[testStarted nodeId='" + id + "' parentNodeId='" + parent + "' name='Given an item' "
                + "captureStandardOutput='false' locationHint='pickleflow://features/" + featureFile + ":" + line + "']";
    }

    private String stepFailed(String id, String message, String thrown) {
        return "##teamcity[testFailed nodeId='" + id + "' name='Given an item' message='" + message + "' details='"
                + thrown + "|n\tat sample.Steps.item(Steps.java:1)|n']";
    }

    private String stepFinished(String id) {
        return "##teamcity[testFinished nodeId='" + id + "' name='Given an item' duration='1']";
    }

    private static PsiElement keyword(PsiFile feature, String line) {
        PsiElement keyword = feature.findElementAt(feature.getText().indexOf(line));
        assertNotNull(keyword);
        return keyword;
    }

    private static Icon icon(PsiElement keyword) {
        RunLineMarkerContributor.Info info = new PickleFlowRunLineMarkerContributor().getInfo(keyword);
        assertNotNull(info);
        return info.icon;
    }

    /** Waits for the console to take what was written, the gutter of {@code keyword} showing {@code expected}. */
    private static void awaitIcon(String message, Icon expected, PsiElement keyword) {
        await(() -> expected.equals(icon(keyword)));
        assertSame(message, expected, icon(keyword));
    }

    private static void await(BooleanSupplier done) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }

    /** Starts a PickleFlow console attached to a process that writes only what the test writes. */
    private Run start() throws ExecutionException {
        PickleFlowRunConfiguration configuration = (PickleFlowRunConfiguration) Objects.requireNonNull(
                        PickleFlowRunConfigurationType.getInstance())
                .getConfigurationFactories()[0].createTemplateConfiguration(getProject());
        PickleFlowConsoleProperties properties = new PickleFlowConsoleProperties(
                configuration, DefaultRunExecutor.getRunExecutorInstance());
        NopProcessHandler process = new NopProcessHandler();
        SMTRunnerConsoleView console = (SMTRunnerConsoleView) SMTestRunnerConnectionUtil.createAndAttachConsole(
                "PickleFlow", process, properties);
        process.startNotify();
        return new Run(console, process);
    }

    /** A run of a console, written to as its process would. */
    private record Run(SMTRunnerConsoleView console, NopProcessHandler process) {

        void write(String... messages) {
            for (String message : List.of(messages)) {
                process.notifyTextAvailable("\n" + message + "\n", ProcessOutputTypes.STDOUT);
            }
        }

        /** Ends the process, and waits for the console to finish the run. */
        void end() {
            process.destroyProcess();
            await(() -> !root().isInProgress());
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }

        SMTestProxy.SMRootTestProxy root() {
            return console.getResultsViewer().getTestsRootNode();
        }

        void dispose() {
            Disposer.dispose(console);
        }
    }

    private static SMTestProxy only(List<? extends SMTestProxy> nodes, String name) {
        SMTestProxy found = nodes.stream().filter(node -> name.equals(node.getName())).findFirst().orElse(null);
        assertNotNull("No node " + name, found);
        return found;
    }

    private static String dump(@Nullable SMTestProxy node) {
        StringBuilder out = new StringBuilder();
        dump(node, 0, out);
        return out.toString();
    }

    private static void dump(@Nullable SMTestProxy node, int depth, StringBuilder out) {
        if (node == null) {
            return;
        }
        out.append("  ".repeat(depth)).append(node.getName()).append(" ").append(RunState.of(node)).append('\n');
        node.getChildren().forEach(child -> dump(child, depth + 1, out));
    }
}
