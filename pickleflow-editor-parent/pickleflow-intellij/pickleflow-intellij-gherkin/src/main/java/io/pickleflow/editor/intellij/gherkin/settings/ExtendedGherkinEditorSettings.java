package io.pickleflow.editor.intellij.gherkin.settings;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import org.jetbrains.annotations.NotNull;

/**
 * How Extended Gherkin editors look to this user, in every project, stored in the IDE's {@code pickleflow-editor.xml}
 * rather than with a project's shared settings. Whether step parameter names are shown is
 * {@linkplain io.pickleflow.editor.intellij.gherkin.ExtendedGherkinInlayHintsProvider an inlay hints setting} instead,
 * which the IDE keeps.
 */
@Service(Service.Level.APP)
@State(name = "ExtendedGherkinEditorSettings", storages = @Storage("pickleflow-editor.xml"))
public final class ExtendedGherkinEditorSettings
        implements PersistentStateComponent<ExtendedGherkinEditorSettings.Settings> {

    /** The stored settings. */
    public static final class Settings {
        /** Whether the arguments of a matched step are colored as step arguments. */
        public boolean highlightStepArguments = true;

        Settings copy() {
            Settings copy = new Settings();
            copy.highlightStepArguments = highlightStepArguments;
            return copy;
        }
    }

    private volatile Settings settings = new Settings();

    public static @NotNull ExtendedGherkinEditorSettings getInstance() {
        return ApplicationManager.getApplication().getService(ExtendedGherkinEditorSettings.class);
    }

    @Override
    public @NotNull Settings getState() {
        return settings;
    }

    @Override
    public void loadState(@NotNull Settings state) {
        settings = state;
    }

    /**
     * @return whether the arguments of a matched step are colored as step arguments
     */
    public boolean highlightStepArguments() {
        return settings.highlightStepArguments;
    }

    /**
     * Colors the arguments of matched steps or stops coloring them, and highlights open feature files again.
     *
     * @param highlight whether to color them
     */
    public void highlightStepArguments(boolean highlight) {
        if (highlight == settings.highlightStepArguments) {
            return;
        }
        Settings updated = settings.copy();
        updated.highlightStepArguments = highlight;
        settings = updated;
        for (Project project : ProjectManager.getInstance().getOpenProjects()) {
            DaemonCodeAnalyzer.getInstance(project).restart();
        }
    }
}
