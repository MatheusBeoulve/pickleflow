package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.configurations.ConfigurationTypeBase;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.openapi.util.NotNullLazyValue;
import io.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import io.pickleflow.editor.intellij.java.PickleFlowJavaBundle;
import org.jetbrains.annotations.NotNull;

/**
 * IntelliJ run configuration type for executing PickleFlow Extended Gherkin features and scenarios.
 */
public final class PickleFlowRunConfigurationType extends ConfigurationTypeBase {

    /** Unique configuration type identifier persisted in {@code .idea/runConfigurations}. */
    public static final String ID = "PickleFlowRunConfiguration";

    /** Creates the PickleFlow run configuration type. */
    public PickleFlowRunConfigurationType() {
        super(
                ID,
                PickleFlowJavaBundle.message("run.config.type.name"),
                PickleFlowJavaBundle.message("run.config.type.description"),
                NotNullLazyValue.createValue(() -> GherkinIcons.FEATURE));
        addFactory(new PickleFlowConfigurationFactory(this));
    }

    /** Returns the registered {@link PickleFlowRunConfigurationType} instance. */
    public static @NotNull PickleFlowRunConfigurationType getInstance() {
        return ConfigurationTypeUtil.findConfigurationType(PickleFlowRunConfigurationType.class);
    }
}
