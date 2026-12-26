package io.github.pickleflow.intellij.java.execution;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.execution.testframework.sm.runner.states.TestStateInfo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The state of the nodes of the project's PickleFlow runs as they run, by their {@code pickleflow://} location: running,
 * or how they finished. The gutter reads it before the results IntelliJ keeps, which it writes only once a run ended,
 * and the open feature files' gutters are repainted as it changes, the changes
 * gathering until the event thread repaints them, so a run of many steps does not repaint each.
 */
@Service(Service.Level.PROJECT)
public final class PickleFlowLiveTestStates {

    private final Project project;
    private final Map<String, Live> states = new ConcurrentHashMap<>();
    private final AtomicBoolean repaintQueued = new AtomicBoolean();

    /** Created by the platform, one per project. */
    public PickleFlowLiveTestStates(Project project) {
        this.project = project;
    }

    /** The project's states. */
    public static PickleFlowLiveTestStates getInstance(Project project) {
        return project.getService(PickleFlowLiveTestStates.class);
    }

    /**
     * How a node of a run is, by its {@code pickleflow://} location.
     *
     * @param run       the run it is of, told apart from the project's other runs
     * @param magnitude its state, {@link TestStateInfo.Magnitude#RUNNING_INDEX} while it runs
     * @param name      its name in the test tree, a step's its keyword and text, such as {@code Given a cart}
     * @param message   why it failed, when it did
     */
    public record Live(int run, TestStateInfo.Magnitude magnitude, String name, @Nullable String message) {

        /** Whether it failed: a failed assertion, or an error. */
        public boolean failed() {
            return failed(magnitude);
        }

        static boolean failed(TestStateInfo.Magnitude magnitude) {
            return magnitude == TestStateInfo.Magnitude.FAILED_INDEX || magnitude == TestStateInfo.Magnitude.ERROR_INDEX;
        }
    }

    /** The state of the node at {@code url}, {@link TestStateInfo.Magnitude#RUNNING_INDEX} while it runs. */
    public TestStateInfo.@Nullable Magnitude state(String url) {
        Live live = states.get(url);
        return live == null ? null : live.magnitude();
    }

    /** How the node at {@code url} is, or {@code null} when no run of this session ran it. */
    public @Nullable Live live(String url) {
        return states.get(url);
    }

    /** The node at {@code url}, named {@code name}, started in {@code run}. */
    void started(int run, String url, String name) {
        update(new Live(run, TestStateInfo.Magnitude.RUNNING_INDEX, name, null), url);
    }

    /** The node at {@code url}, named {@code name}, finished in {@code run} as {@code magnitude}. */
    void finished(int run, String url, String name, TestStateInfo.Magnitude magnitude, @Nullable String message) {
        update(new Live(run, magnitude, name, Live.failed(magnitude) ? message : null), url);
    }

    /** The run ended with the node at {@code url} still running, as when it was stopped: it shows no state. */
    void stopped(String url) {
        Live live = states.get(url);
        if (live != null && live.magnitude() == TestStateInfo.Magnitude.RUNNING_INDEX && states.remove(url, live)) {
            queueRepaint();
        }
    }

    /**
     * Sets the node at {@code url} as {@code next}, unless it failed earlier in the same run: a step of an outline is
     * at one place for all its examples' rows, and one row failing it fails the step there.
     */
    private void update(Live next, String url) {
        boolean[] changed = {false};
        states.compute(url, (key, current) -> {
            if (current != null && current.run() == next.run() && current.failed() && !worse(next, current)) {
                return current;
            }
            changed[0] = !next.equals(current);
            return next;
        });
        if (changed[0]) {
            queueRepaint();
        }
    }

    /** Whether {@code next} failed worse than {@code current}: an error after a failed assertion. */
    private static boolean worse(Live next, Live current) {
        return next.magnitude() == TestStateInfo.Magnitude.ERROR_INDEX
                && current.magnitude() == TestStateInfo.Magnitude.FAILED_INDEX;
    }

    private void queueRepaint() {
        if (repaintQueued.compareAndSet(false, true)) {
            // what changes until the event thread gets to it is repainted at once
            ApplicationManager.getApplication().invokeLater(this::repaint, project.getDisposed());
        }
    }

    /** Has the open feature files compute their gutters again. */
    private void repaint() {
        repaintQueued.set(false);
        PsiManager psiManager = PsiManager.getInstance(project);
        DaemonCodeAnalyzer daemon = DaemonCodeAnalyzer.getInstance(project);
        for (VirtualFile file : FileEditorManager.getInstance(project).getOpenFiles()) {
            if (file.isValid() && "feature".equalsIgnoreCase(file.getExtension())) {
                PsiFile psi = psiManager.findFile(file);
                if (psi != null) {
                    daemon.restart(psi);
                }
            }
        }
    }
}
