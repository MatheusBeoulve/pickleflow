package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.testframework.AbstractTestProxy;
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.openapi.ui.ComponentContainer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reruns only the failed PickleFlow scenarios from the active test results tree, the scenarios of the failed steps.
 */
public final class PickleFlowRerunFailedTestsAction extends AbstractRerunFailedTestsAction {

    /** The {@code metainfo} the TeamCity reporter gives a scenario's suite. */
    private static final String SCENARIO_METAINFO = "scenario";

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

    static List<String> collectFailedTargets(List<? extends AbstractTestProxy> failedTests) {
        Set<String> targets = new LinkedHashSet<>();
        for (AbstractTestProxy test : failedTests) {
            AbstractTestProxy target = scenarioOf(test);
            if (target == null) {
                if (!test.isLeaf()) {
                    continue; // a feature or rule failing through its children reruns those
                }
                target = test;
            }
            String url = target.getLocationUrl();
            String prefix = PickleFlowRunSupport.LOCATION_PROTOCOL + "://";
            if (url != null && url.startsWith(prefix)) {
                targets.add(url.substring(prefix.length()));
            }
        }
        return new ArrayList<>(targets);
    }

    /**
     * The scenario a failed node is or is in, as the reporter marks it with {@code metainfo}: a failed step or around
     * reruns its scenario. {@code null} outside any scenario, such as for a broken feature.
     */
    private static @Nullable AbstractTestProxy scenarioOf(AbstractTestProxy test) {
        for (AbstractTestProxy node = test; node != null; node = node.getParent()) {
            if (node instanceof SMTestProxy proxy && SCENARIO_METAINFO.equals(proxy.getMetainfo())) {
                return node;
            }
        }
        return null;
    }
}
