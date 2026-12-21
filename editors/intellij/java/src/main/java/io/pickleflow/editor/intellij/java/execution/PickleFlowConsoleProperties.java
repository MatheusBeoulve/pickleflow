package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.execution.ui.ConsoleView;
import org.jetbrains.annotations.NotNull;

/**
 * {@link SMTRunnerConsoleProperties} configuring the hierarchical PickleFlow test results tree, source navigation,
 * and rerun-failed-tests support.
 */
public final class PickleFlowConsoleProperties extends SMTRunnerConsoleProperties {

    /** Creates console properties for {@code configuration} and {@code executor}. */
    public PickleFlowConsoleProperties(@NotNull PickleFlowRunConfiguration configuration,
                                       @NotNull Executor executor) {
        super(configuration, "PickleFlow", executor);
        setIdBasedTestTree(true);
        // IntelliJ defaults HIDE_PASSED_TESTS to true, which hides passing scenarios and their suites in the tree
        // on fresh installations; default to showing passed tests while keeping the user's toolbar toggle persistent.
        setIfUndefined(TestConsoleProperties.HIDE_PASSED_TESTS, false);
    }

    @Override
    @SuppressWarnings("deprecation") // Still consumed by OutputToGeneralTestEventsConverter in 2024.3 and 2026.2.
    public boolean serviceMessageHasNewLinePrefix() {
        return true;
    }

    @Override
    public @NotNull SMTestLocator getTestLocator() {
        return PickleFlowTestLocator.INSTANCE;
    }

    @Override
    public @NotNull AbstractRerunFailedTestsAction createRerunFailedTestsAction(@NotNull ConsoleView consoleView) {
        return new PickleFlowRerunFailedTestsAction(consoleView, this);
    }
}
