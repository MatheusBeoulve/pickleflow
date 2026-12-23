package io.github.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.testframework.AbstractTestProxy;

import java.util.List;

/** Lets integration tests outside this package see what rerunning the failed tests of a tree selects. */
public final class RerunTargets {

    private RerunTargets() {
    }

    /**
     * @param failedTests the failed nodes of a results tree
     * @return the {@code --select} targets rerunning them passes
     */
    public static List<String> of(List<? extends AbstractTestProxy> failedTests) {
        return PickleFlowRerunFailedTestsAction.collectFailedTargets(failedTests);
    }
}
