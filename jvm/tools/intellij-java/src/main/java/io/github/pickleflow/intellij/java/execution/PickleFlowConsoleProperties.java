package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.Location;
import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction;
import com.intellij.execution.testframework.sm.SMCustomMessagesParsing;
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.pom.Navigatable;
import org.jspecify.annotations.Nullable;

/**
 * {@link SMTRunnerConsoleProperties} configuring the hierarchical PickleFlow test results tree, source navigation,
 * and rerun-failed-tests support.
 */
public final class PickleFlowConsoleProperties extends SMTRunnerConsoleProperties
        implements SMCustomMessagesParsing {

    /** Creates console properties for {@code configuration} and {@code executor}. */
    public PickleFlowConsoleProperties(PickleFlowRunConfiguration configuration,
                                       Executor executor) {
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

    /** Reads the run's messages telling failed assertions from errors, which the reporter does not. */
    @Override
    public OutputToGeneralTestEventsConverter createTestEventsConverter(String testFrameworkName,
                                                                       TestConsoleProperties consoleProperties) {
        return new PickleFlowEventsConverter(testFrameworkName, consoleProperties);
    }

    /**
     * Where a failed step's failure happened in the project's code, such as the step definition's line that asserted,
     * for opening the failure from the test tree; without one, the step in its feature file.
     */
    @Override
    public @Nullable Navigatable getErrorNavigatable(Location<?> location, String stacktrace) {
        Navigatable source = FailureSource.of(getProject(), stacktrace);
        return source != null ? source : super.getErrorNavigatable(location, stacktrace);
    }

    @Override
    public SMTestLocator getTestLocator() {
        return PickleFlowTestLocator.INSTANCE;
    }

    @Override
    public AbstractRerunFailedTestsAction createRerunFailedTestsAction(ConsoleView consoleView) {
        return new PickleFlowRerunFailedTestsAction(consoleView, this);
    }
}
