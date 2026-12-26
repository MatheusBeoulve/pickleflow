package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.testframework.sm.runner.SMTRunnerEventsAdapter;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.openapi.project.Project;
import org.jspecify.annotations.Nullable;

/**
 * Follows the project's test runs into {@link PickleFlowLiveTestStates}, the nodes of PickleFlow runs only: those whose
 * location is {@code pickleflow://}.
 */
public final class PickleFlowTestStatusListener extends SMTRunnerEventsAdapter {

    private static final String PREFIX = PickleFlowRunSupport.LOCATION_PROTOCOL + "://";

    private final Project project;

    /** Created by the platform for {@code project}. */
    public PickleFlowTestStatusListener(Project project) {
        this.project = project;
    }

    @Override
    public void onSuiteStarted(SMTestProxy suite) {
        started(suite);
    }

    @Override
    public void onTestStarted(SMTestProxy test) {
        started(test);
    }

    @Override
    public void onSuiteFinished(SMTestProxy suite) {
        finished(suite);
    }

    @Override
    public void onTestFinished(SMTestProxy test) {
        finished(test);
    }

    @Override
    public void onTestingFinished(SMTestProxy.SMRootTestProxy root) {
        for (SMTestProxy node : root.getAllTests()) {
            String url = url(node);
            if (url == null) {
                continue;
            }
            RunState state = RunState.of(node);
            if (state == RunState.RUNNING) {
                states().stopped(url);
            } else if (states().state(url) == RunState.RUNNING) {
                states().finished(runOf(node), url, node.getName(), state, node.getErrorMessage(), line(node, url));
            }
        }
    }

    private void started(SMTestProxy node) {
        String url = url(node);
        if (url != null) {
            states().started(runOf(node), url, node.getName(), PickleFlowRunSupport.lineText(project, url));
        }
    }

    private void finished(SMTestProxy node) {
        String url = url(node);
        if (url != null) {
            states().finished(runOf(node), url, node.getName(), RunState.ofMagnitude(node.getMagnitude()),
                    node.getErrorMessage(), line(node, url));
        }
    }

    private PickleFlowLiveTestStates states() {
        return PickleFlowLiveTestStates.getInstance(project);
    }

    /** The text {@code node}'s line had when it started in this run, else as it reads now. */
    private @Nullable String line(SMTestProxy node, String url) {
        PickleFlowLiveTestStates.Live started = states().live(url);
        return started != null && started.run() == runOf(node) && started.line() != null
                ? started.line()
                : PickleFlowRunSupport.lineText(project, url);
    }

    /** The run {@code node} is of, by the root of its tree. */
    private static int runOf(SMTestProxy node) {
        SMTestProxy root = node;
        for (SMTestProxy parent = node.getParent(); parent != null; parent = parent.getParent()) {
            root = parent;
        }
        return System.identityHashCode(root);
    }

    private static @Nullable String url(SMTestProxy node) {
        String url = node.getLocationUrl();
        return url != null && url.startsWith(PREFIX) ? url : null;
    }
}
