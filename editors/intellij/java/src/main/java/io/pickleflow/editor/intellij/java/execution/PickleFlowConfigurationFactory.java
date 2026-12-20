package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

/**
 * Factory creating {@link PickleFlowRunConfiguration} instances.
 */
public final class PickleFlowConfigurationFactory extends ConfigurationFactory {

    /** Stable factory identifier. */
    public static final String ID = "PickleFlowConfigurationFactory";

    /** Creates a factory bound to {@code type}. */
    public PickleFlowConfigurationFactory(@NotNull ConfigurationType type) {
        super(type);
    }

    @Override
    public @NotNull String getId() {
        return ID;
    }

    @Override
    public @NotNull RunConfiguration createTemplateConfiguration(@NotNull Project project) {
        return new PickleFlowRunConfiguration(project, this, "PickleFlow");
    }
}
