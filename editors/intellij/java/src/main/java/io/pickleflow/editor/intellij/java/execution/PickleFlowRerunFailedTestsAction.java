package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.testframework.AbstractTestProxy;
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction;
import com.intellij.openapi.ui.ComponentContainer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reruns only the failed PickleFlow scenarios from the active test results tree.
 */
public final class PickleFlowRerunFailedTestsAction extends AbstractRerunFailedTestsAction {

    /** Creates the action bound to {@code componentContainer} and {@code consoleProperties}. */
    public PickleFlowRerunFailedTestsAction(@NotNull ComponentContainer componentContainer,
                                            @NotNull PickleFlowConsoleProperties consoleProperties) {
        super(componentContainer);
        init(consoleProperties);
    }

    @Override
    protected @Nullable MyRunProfile getRunProfile(@NotNull ExecutionEnvironment environment) {
        PickleFlowRunConfiguration config = (PickleFlowRunConfiguration) myConsoleProperties.getConfiguration();
        List<String> failedTargets = collectFailedTargets(getFailedTests(config.getProject()));
        if (failedTargets.isEmpty()) {
            return null;
        }
        return new MyRunProfile(config) {
            @Override
            public @NotNull RunProfileState getState(@NotNull Executor executor,
                                                     @NotNull ExecutionEnvironment env) {
                return new PickleFlowRunProfileState(env, config, failedTargets);
            }
        };
    }

    private static List<String> collectFailedTargets(List<AbstractTestProxy> failedTests) {
        Set<String> targets = new LinkedHashSet<>();
        for (AbstractTestProxy test : failedTests) {
            if (!test.isLeaf()) {
                continue;
            }
            String url = test.getLocationUrl();
            String prefix = PickleFlowRunSupport.LOCATION_PROTOCOL + "://";
            if (url != null && url.startsWith(prefix)) {
                targets.add(url.substring(prefix.length()));
            }
        }
        return new ArrayList<>(targets);
    }
}
