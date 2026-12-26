package io.github.pickleflow.intellij.java.execution;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;

/**
 * How PickleFlow runs show in this user's test tree and feature-file gutter, in every project, stored in the IDE's
 * {@code pickleflow-test-tree.xml} rather than with a project's shared settings. A run reads the tree settings when it
 * starts; the gutter reads its settings each time it is drawn.
 */
@Service(Service.Level.APP)
@State(name = "PickleFlowTestTreeSettings", storages = @Storage("pickleflow-test-tree.xml"))
public final class PickleFlowTestTreeSettings implements PersistentStateComponent<PickleFlowTestTreeSettings.Settings> {

    /** The stored settings. */
    public static final class Settings {
        /**
         * Whether the arounds and configurers wrapping the Gherkin nodes are nodes of the tree too; hidden, what
         * fails in one fails the node it wraps.
         */
        public boolean showArounds = true;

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
        settings = state;
    }

    /**
     * @return whether the arounds and configurers wrapping the Gherkin nodes are nodes of the tree too
     */
    public boolean showArounds() {
        return settings.showArounds;
    }

    /**
     * Shows or hides the arounds and configurers in the trees of the runs that start from now on.
     *
     * @param show whether to show them
     */
    public void showArounds(boolean show) {
        Settings updated = copy();
        updated.showArounds = show;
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
        copy.showArounds = current.showArounds;
        copy.examplesRunIcon = current.examplesRunIcon;
        copy.examplesRowRunIcons = current.examplesRowRunIcons;
        return copy;
    }

    /**
     * @return the {@code pickleflow.reporting.teamcity.detail} a run starting now writes its tree with
     */
    String teamCityDetail() {
        return showArounds() ? "arounds" : "steps";
    }
}
