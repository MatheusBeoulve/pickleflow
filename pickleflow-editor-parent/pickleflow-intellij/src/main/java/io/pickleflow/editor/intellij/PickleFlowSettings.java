package io.pickleflow.editor.intellij;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Project-scoped settings for the PickleFlow Language Server.
 */
@Service(Service.Level.PROJECT)
@State(name = "PickleFlowSettings", storages = @Storage("pickleflow.xml"))
public final class PickleFlowSettings implements PersistentStateComponent<PickleFlowSettings.State> {

    /**
     * Serializable plugin settings state.
     */
    public static final class State {
        public String dialects = "standard";
        public boolean strictTags = false;
        public boolean allowFlags = false;
        public boolean codeLens = false;
        public String disabledProviders = "";
        public String vocabularyJsonPath = "";
        public String serverJarPath = "";

        public State copy() {
            State copy = new State();
            copy.dialects = this.dialects;
            copy.strictTags = this.strictTags;
            copy.allowFlags = this.allowFlags;
            copy.codeLens = this.codeLens;
            copy.disabledProviders = this.disabledProviders;
            copy.vocabularyJsonPath = this.vocabularyJsonPath;
            copy.serverJarPath = this.serverJarPath;
            return copy;
        }
    }

    private State state = new State();

    public static @NotNull PickleFlowSettings getInstance(@NotNull Project project) {
        return project.getService(PickleFlowSettings.class);
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        this.state = Objects.requireNonNull(state, "state").copy();
    }

    public @NotNull Map<String, Object> toLspOptions(@Nullable String classpath, @Nullable String sourcepath) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("dialects", state.dialects != null && !state.dialects.isBlank() ? state.dialects.strip() : "standard");
        options.put("strictTags", state.strictTags);
        options.put("allowFlags", state.allowFlags);
        options.put("codeLens", state.codeLens);
        if (state.disabledProviders != null && !state.disabledProviders.isBlank()) {
            options.put("disabledProviders", state.disabledProviders.strip());
        }
        if (state.vocabularyJsonPath != null && !state.vocabularyJsonPath.isBlank()) {
            options.put("vocabulary.json", state.vocabularyJsonPath.strip());
        }
        if (classpath != null && !classpath.isBlank()) {
            options.put("jvm.classpath", classpath);
        }
        if (sourcepath != null && !sourcepath.isBlank()) {
            options.put("jvm.sourcepath", sourcepath);
        }
        return Map.copyOf(options);
    }
}
