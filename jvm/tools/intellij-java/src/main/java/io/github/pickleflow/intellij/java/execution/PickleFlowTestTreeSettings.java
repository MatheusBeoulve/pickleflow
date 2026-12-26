package io.github.pickleflow.intellij.java.execution;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;

/**
 * How PickleFlow runs show in this user's test tree, in every project, stored in the IDE's
 * {@code pickleflow-test-tree.xml} rather than with a project's shared settings. A run reads it when it starts.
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
        Settings updated = new Settings();
        updated.showArounds = show;
        settings = updated;
    }

    /**
     * @return the {@code pickleflow.reporting.teamcity.detail} a run starting now writes its tree with
     */
    String teamCityDetail() {
        return showArounds() ? "arounds" : "steps";
    }
}
