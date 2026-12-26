package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.testframework.AbstractTestProxy;
import com.intellij.execution.testframework.TestTreeView;
import com.intellij.execution.testframework.sm.runner.SMTestProxy;
import com.intellij.execution.testframework.sm.runner.states.TestStateInfo;
import com.intellij.execution.testframework.sm.runner.ui.SMTestRunnerResultsForm;
import com.intellij.execution.testframework.sm.runner.ui.TestResultsViewer;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.Disposer;

import javax.swing.tree.TreePath;

/**
 * When a run ends, leaves open in the test tree only what failed: the run opened every node it ran, tracking it, and
 * now the nodes that passed, were skipped or were retried close, and the features, rules, scenarios and arounds that
 * failed open down to what failed in them.
 */
final class FailedPathsExpansion implements TestResultsViewer.EventsListener, Disposable {

    private final SMTestRunnerResultsForm form;
    /** Whether the form went away, its tree with it. */
    private volatile boolean disposed;

    private FailedPathsExpansion(SMTestRunnerResultsForm form) {
        this.form = form;
    }

    /** Has {@code form} leave open only what failed when its run ends. */
    static void install(SMTestRunnerResultsForm form) {
        FailedPathsExpansion expansion = new FailedPathsExpansion(form);
        Disposer.register(form, expansion);
        form.addEventsListener(expansion);
    }

    @Override
    public void dispose() {
        disposed = true;
    }

    @Override
    public void onTestingFinished(TestResultsViewer sender) {
        // after the tree took the run's last nodes, which it does on the event thread
        ApplicationManager.getApplication().invokeLater(this::apply, ignored -> disposed);
    }

    private void apply() {
        TestTreeView tree = form.getTreeView();
        if (tree == null) {
            return;
        }
        // bottom-up, so collapsing a node does not move the rows still to visit; the root stays open
        for (int row = tree.getRowCount() - 1; row > 0; row--) {
            TreePath path = tree.getPathForRow(row);
            if (path == null || !tree.isExpanded(path)) {
                continue;
            }
            AbstractTestProxy test = tree.getSelectedTest(path);
            if (test != null && !failed(test)) {
                tree.collapsePath(path);
            }
        }
        for (SMTestProxy test : form.getTestsRootNode().getAllTests()) {
            if (!test.isLeaf() && failed(test)) {
                form.getTreeBuilder().expand(test);
            }
        }
    }

    /** Whether {@code test} failed or holds what failed: skipped, pending and retried are not failures here. */
    private static boolean failed(AbstractTestProxy test) {
        if (!(test instanceof SMTestProxy proxy)) {
            return false;
        }
        TestStateInfo.Magnitude magnitude = proxy.getMagnitudeInfo();
        return magnitude == TestStateInfo.Magnitude.FAILED_INDEX || magnitude == TestStateInfo.Magnitude.ERROR_INDEX;
    }
}
