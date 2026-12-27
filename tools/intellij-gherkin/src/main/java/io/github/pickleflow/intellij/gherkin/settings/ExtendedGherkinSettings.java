package io.github.pickleflow.intellij.gherkin.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;

import java.util.Objects;

/**
 * The project's PickleFlow settings, stored in {@code .idea/pickleflow.xml}: the {@link TagPolicy}, and
 * whether a configuration file ({@code .properties} or {@code .json}) overrides it.
 */
@Service(Service.Level.PROJECT)
@State(name = "ExtendedGherkinSettings", storages = @Storage("pickleflow.xml"))
public final class ExtendedGherkinSettings implements PersistentStateComponent<ExtendedGherkinSettings.Settings> {

    /** Where the configuration file is looked for unless the settings name another. */
    public static final String DEFAULT_PROPERTIES_FILE = "pickleflow.properties";

    /** The stored settings. */
    public static final class Settings {
        /** What a tag that no {@code @Meta} annotation declares is. */
        public TagPolicy.Strictness strictTags = TagPolicy.Strictness.OFF;
        /** Whether plain flag tags stay allowed when strict. */
        public boolean allowFlags;
        /** Whether {@link #propertiesFile} overrides the two settings above, key by key. */
        public boolean usePropertiesFile;
        /** The properties file: absolute, or relative to the project directory. */
        public String propertiesFile = DEFAULT_PROPERTIES_FILE;
    }

    private final Project project;
    private volatile Settings settings = new Settings();

    public ExtendedGherkinSettings(Project project) {
        this.project = project;
    }

    public static ExtendedGherkinSettings getInstance(Project project) {
        return project.getService(ExtendedGherkinSettings.class);
    }

    @Override
    public Settings getState() {
        return settings;
    }

    @Override
    public void loadState(Settings state) {
        settings = state;
        changed();
    }

    /**
     * @return the policy as the settings give it, before any properties file
     */
    public TagPolicy tagPolicy() {
        Settings current = settings;
        return new TagPolicy(current.strictTags, current.allowFlags);
    }

    /**
     * @return whether the properties file overrides {@link #tagPolicy()}
     */
    public boolean usePropertiesFile() {
        return settings.usePropertiesFile;
    }

    /**
     * @return the properties file: absolute, or relative to the project directory
     */
    public String propertiesFile() {
        return Objects.requireNonNullElse(settings.propertiesFile, "");
    }

    /**
     * Replaces the settings and reanalyzes the project's feature files.
     *
     * @param tagPolicy         the policy
     * @param usePropertiesFile whether {@code propertiesFile} overrides it
     * @param propertiesFile    the properties file: absolute, or relative to the project directory
     */
    public void update(TagPolicy tagPolicy, boolean usePropertiesFile, String propertiesFile) {
        Settings updated = new Settings();
        updated.strictTags = tagPolicy.strictness();
        updated.allowFlags = tagPolicy.allowFlags();
        updated.usePropertiesFile = usePropertiesFile;
        updated.propertiesFile = propertiesFile;
        settings = updated;
        changed();
    }

    private void changed() {
        ExtendedGherkinLanguageService service = project.getServiceIfCreated(ExtendedGherkinLanguageService.class);
        if (service != null) {
            service.tagPolicyChanged();
        }
    }
}
