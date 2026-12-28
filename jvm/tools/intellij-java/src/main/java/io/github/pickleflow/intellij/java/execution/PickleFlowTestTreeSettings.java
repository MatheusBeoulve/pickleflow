package io.github.pickleflow.intellij.java.execution;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import org.jspecify.annotations.Nullable;

/**
 * How PickleFlow runs show in this user's test tree and feature-file gutter, in every project, stored in the IDE's
 * {@code pickleflow-test-tree.xml} rather than with a project's shared settings. A run reads the tree settings when it
 * starts; the gutter reads its settings each time it is drawn.
 */
@Service(Service.Level.APP)
@State(name = "PickleFlowTestTreeSettings", storages = @Storage("pickleflow-test-tree.xml"))
public final class PickleFlowTestTreeSettings implements PersistentStateComponent<PickleFlowTestTreeSettings.Settings> {

    /** How much detail PickleFlow runs emit into the IDE test tree. */
    public enum TestTreeDetail {
        /** Show features, rules, and scenarios only. */
        SCENARIOS("scenarios"),
        /** Show steps under scenarios, hiding arounds and configurers. */
        STEPS("steps"),
        /** Show arounds and configurers wrapping the Gherkin nodes. */
        AROUNDS("arounds");

        private final String propertyValue;

        TestTreeDetail(String propertyValue) {
            this.propertyValue = propertyValue;
        }

        /** @return the {@code pickleflow.reporting.teamcity.detail} property value */
        public String propertyValue() {
            return propertyValue;
        }
    }

    /** The stored settings. */
    public static final class Settings {
        /**
         * How much detail runs emit into the IDE test tree ({@code scenarios}, {@code steps}, or {@code arounds}).
         */
        public @Nullable TestTreeDetail testTreeDetail = TestTreeDetail.STEPS;

        /**
         * Legacy flag kept in sync for existing XML state compatibility.
         *
         * @deprecated use {@link #testTreeDetail}
         */
        @Deprecated
        @SuppressWarnings("DeprecatedIsStillUsed") // kept in sync for legacy XML state compatibility
        public boolean showArounds;

        /** Default parallelism for runs whose run configuration leaves parallelism at {@code 0} (auto). */
        public int defaultParallelism;

        /** Whether an {@code Examples} keyword line carries a run icon, running all its rows; off by default. */
        public boolean examplesRunIcon;

        /** Whether each data row of an {@code Examples} table carries a run icon, running that row; off by default. */
        public boolean examplesRowRunIcons;
    }

    private volatile Settings settings = new Settings();

    public static PickleFlowTestTreeSettings getInstance() {
        return ApplicationManager.getApplication().getService(PickleFlowTestTreeSettings.class);
    }

    @Override
    public Settings getState() {
        return settings;
    }

    @Override
    public void loadState(Settings state) {
        if (state.testTreeDetail == null) {
            state.testTreeDetail = state.showArounds ? TestTreeDetail.AROUNDS : TestTreeDetail.STEPS;
        }
        settings = state;
    }

    /**
     * @return the configured test tree detail level
     */
    public TestTreeDetail testTreeDetail() {
        TestTreeDetail detail = settings.testTreeDetail;
        return detail != null ? detail : TestTreeDetail.STEPS;
    }

    /**
     * Sets the test tree detail level for runs that start from now on.
     *
     * @param detail the detail level
     */
    public void testTreeDetail(TestTreeDetail detail) {
        Settings updated = copy();
        updated.testTreeDetail = detail;
        updated.showArounds = detail == TestTreeDetail.AROUNDS;
        settings = updated;
    }

    /**
     * @return whether the arounds and configurers wrapping the Gherkin nodes are nodes of the tree too
     */
    public boolean showArounds() {
        return testTreeDetail() == TestTreeDetail.AROUNDS;
    }

    /**
     * Shows or hides the arounds and configurers in the trees of the runs that start from now on.
     *
     * @param show whether to show them
     */
    public void showArounds(boolean show) {
        testTreeDetail(show ? TestTreeDetail.AROUNDS : TestTreeDetail.STEPS);
    }

    /**
     * @return default parallelism for runs whose run configuration leaves parallelism at {@code 0} (auto)
     */
    public int defaultParallelism() {
        return Math.max(0, settings.defaultParallelism);
    }

    /**
     * Sets the default parallelism for runs that start from now on.
     *
     * @param parallelism non-negative integer ({@code 0} = auto)
     */
    public void defaultParallelism(int parallelism) {
        Settings updated = copy();
        updated.defaultParallelism = Math.max(0, parallelism);
        settings = updated;
    }

    /**
     * @return whether an {@code Examples} keyword line carries a run icon
     */
    public boolean examplesRunIcon() {
        return settings.examplesRunIcon;
    }

    /**
     * Shows or hides the run icon on {@code Examples} keyword lines; open editors redraw their gutters.
     *
     * @param show whether to show it
     */
    public void examplesRunIcon(boolean show) {
        Settings updated = copy();
        updated.examplesRunIcon = show;
        settings = updated;
        redrawGutters();
    }

    /**
     * @return whether each data row of an {@code Examples} table carries a run icon
     */
    public boolean examplesRowRunIcons() {
        return settings.examplesRowRunIcons;
    }

    /**
     * Shows or hides the run icons on the data rows of {@code Examples} tables; open editors redraw their gutters.
     *
     * @param show whether to show them
     */
    public void examplesRowRunIcons(boolean show) {
        Settings updated = copy();
        updated.examplesRowRunIcons = show;
        settings = updated;
        redrawGutters();
    }

    /** Has every open project redraw its editors' gutters, so they show the icons as now set. */
    private static void redrawGutters() {
        for (Project project : ProjectManager.getInstance().getOpenProjects()) {
            if (!project.isDisposed()) {
                DaemonCodeAnalyzer.getInstance(project).restart();
            }
        }
    }

    private Settings copy() {
        Settings current = settings;
        Settings copy = new Settings();
        copy.testTreeDetail = current.testTreeDetail != null ? current.testTreeDetail : TestTreeDetail.STEPS;
        copy.showArounds = copy.testTreeDetail == TestTreeDetail.AROUNDS;
        copy.defaultParallelism = Math.max(0, current.defaultParallelism);
        copy.examplesRunIcon = current.examplesRunIcon;
        copy.examplesRowRunIcons = current.examplesRowRunIcons;
        return copy;
    }

    /**
     * @return the {@code pickleflow.reporting.teamcity.detail} a run starting now writes its tree with
     */
    String teamCityDetail() {
        return testTreeDetail().propertyValue();
    }
}
