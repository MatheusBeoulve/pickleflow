package io.github.pickleflow.intellij.java;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.NopProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.execution.testframework.sm.runner.states.TestStateInfo;
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.intellij.java.execution.PickleFlowConsoleProperties;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfiguration;
import io.github.pickleflow.intellij.java.execution.PickleFlowRunConfigurationType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * The test tree as a PickleFlow run's TeamCity messages build it, the messages written as the reporter writes them:
 * how its nodes end up, for the tree and the gutter.
 */
public class PickleFlowTestTreeMessagesIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    public void testAScenarioThatPassedOnRetryPasses() throws ExecutionException {
        SMTRunnerConsoleView console = run(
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
                "##teamcity[testSuiteFinished nodeId='retry.feature:3' parentNodeId='0' name='Flaky' duration='2']");
        try {
            SMTestProxy scenario = only(console.getResultsViewer().getTestsRootNode().getChildren(), "Flaky");
            assertEquals(dump(scenario), TestStateInfo.Magnitude.PASSED_INDEX, scenario.getMagnitudeInfo());
            assertEquals("Expected the retried attempt's step to finish, its failure in its output.\n" + dump(scenario),
                    TestStateInfo.Magnitude.PASSED_INDEX, scenario.getChildren().get(0).getMagnitudeInfo());
        } finally {
            Disposer.dispose(console);
        }
    }

    /** Runs {@code messages} through a PickleFlow console as a process writes them, and returns the console. */
    private SMTRunnerConsoleView run(String... messages) throws ExecutionException {
        PickleFlowRunConfiguration configuration = (PickleFlowRunConfiguration) Objects.requireNonNull(
                        PickleFlowRunConfigurationType.getInstance())
                .getConfigurationFactories()[0].createTemplateConfiguration(getProject());
        PickleFlowConsoleProperties properties = new PickleFlowConsoleProperties(
                configuration, DefaultRunExecutor.getRunExecutorInstance());
        NopProcessHandler process = new NopProcessHandler();
        SMTRunnerConsoleView console = (SMTRunnerConsoleView) SMTestRunnerConnectionUtil.createAndAttachConsole(
                "PickleFlow", process, properties);
        process.startNotify();
        for (String message : List.of(messages)) {
            process.notifyTextAvailable("\n" + message + "\n", ProcessOutputTypes.STDOUT);
        }
        process.destroyProcess();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        SMTestProxy.SMRootTestProxy root = console.getResultsViewer().getTestsRootNode();
        while (root.isInProgress() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        return console;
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
        out.append("  ".repeat(depth)).append(node.getName()).append(" ").append(node.getMagnitudeInfo()).append('\n');
        node.getChildren().forEach(child -> dump(child, depth + 1, out));
    }
}
