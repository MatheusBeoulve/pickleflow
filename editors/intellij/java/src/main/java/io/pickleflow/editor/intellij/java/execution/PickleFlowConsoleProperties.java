package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.execution.ui.ConsoleView;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
    }

    @Override
    public @NotNull SMTestLocator getTestLocator() {
        return PickleFlowTestLocator.INSTANCE;
    }

    @Override
    public @Nullable AbstractRerunFailedTestsAction createRerunFailedTestsAction(@NotNull ConsoleView consoleView) {
        return new PickleFlowRerunFailedTestsAction(consoleView, this);
    }

    @Override
    public boolean isPrintTestingStartedTime() {
        return TestConsoleProperties.SHOW_INLINE_STATISTICS.value(this);
    }
}
