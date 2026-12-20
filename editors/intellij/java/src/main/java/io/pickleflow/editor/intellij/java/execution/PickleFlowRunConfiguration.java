package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.JavaRunConfigurationBase;
import com.intellij.execution.ShortenCommandLine;
import com.intellij.execution.configuration.EnvironmentVariablesComponent;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.JavaRunConfigurationModule;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.configurations.RuntimeConfigurationException;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.InvalidDataException;
import com.intellij.openapi.util.JDOMExternalizerUtil;
import com.intellij.openapi.util.WriteExternalException;
import io.pickleflow.editor.intellij.java.PickleFlowJavaBundle;
import io.pickleflow.gherkin.model.query.Queries;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.Serial;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Run configuration launching {@code io.pickleflow.runner.core.PickleFlowMain} on a module's test classpath.
 */
public final class PickleFlowRunConfiguration extends JavaRunConfigurationBase {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final String FIELD_TARGET_KIND = "PICKLEFLOW_TARGET_KIND";
    private static final String FIELD_TARGET_PATH = "PICKLEFLOW_TARGET_PATH";
    private static final String FIELD_LINE_NUMBER = "PICKLEFLOW_LINE_NUMBER";
    private static final String FIELD_QUERY = "PICKLEFLOW_QUERY";
    private static final String FIELD_PARALLELISM = "PICKLEFLOW_PARALLELISM";
    private static final String FIELD_VM_PARAMETERS = "PICKLEFLOW_VM_PARAMETERS";
    private static final String FIELD_PROGRAM_PARAMETERS = "PICKLEFLOW_PROGRAM_PARAMETERS";
    private static final String FIELD_WORKING_DIRECTORY = "PICKLEFLOW_WORKING_DIRECTORY";
    private static final String FIELD_PASS_PARENT_ENVS = "PICKLEFLOW_PASS_PARENT_ENVS";
    private static final String FIELD_ALT_JRE_PATH = "PICKLEFLOW_ALT_JRE_PATH";
    private static final String FIELD_ALT_JRE_ENABLED = "PICKLEFLOW_ALT_JRE_ENABLED";
    private static final String FIELD_SHORTEN_CMD = "PICKLEFLOW_SHORTEN_CMD";

    private PickleFlowRunTargetKind targetKind = PickleFlowRunTargetKind.ALL;
    private String targetPath = "";
    private int lineNumber;
    private String query = "";
    private int parallelism;
    private String vmParameters = "";
    private String programParameters = "";
    private @Nullable String workingDirectory;
    private LinkedHashMap<String, String> envs = new LinkedHashMap<>();
    private boolean passParentEnvs = true;
    private @Nullable String alternativeJrePath;
    private boolean alternativeJrePathEnabled;
    private @Nullable ShortenCommandLine shortenCommandLine;

    /** Creates a new PickleFlow run configuration. */
    public PickleFlowRunConfiguration(@NotNull Project project,
                                      @NotNull ConfigurationFactory factory,
                                      @NotNull String name) {
        super(name, new JavaRunConfigurationModule(project, true), factory);
    }

    @Override
    public @NotNull SettingsEditor<? extends RunConfiguration> getConfigurationEditor() {
        return new PickleFlowSettingsEditor(getProject());
    }

    @Override
    public @NotNull Collection<Module> getValidModules() {
        return Arrays.asList(ModuleManager.getInstance(getProject()).getModules());
    }

    @Override
    public void checkConfiguration() throws RuntimeConfigurationException {
        Module module = getConfigurationModule().getModule();
        if (module == null) {
            throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.no.module"));
        }
        if (!PickleFlowRunSupport.hasMainClass(module)) {
            throw new RuntimeConfigurationError(
                    PickleFlowJavaBundle.message("run.config.error.no.main", module.getName()));
        }
        switch (targetKind) {
            case DIRECTORY, FEATURE_FILE -> {
                if (targetPath.isBlank()) {
                    throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.no.target"));
                }
            }
            case LINE -> {
                if (targetPath.isBlank()) {
                    throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.no.target"));
                }
                if (lineNumber <= 0) {
                    throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.bad.line"));
                }
            }
            case QUERY -> {
                if (query.isBlank()) {
                    throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.no.query"));
                }
            }
            case ALL -> {
                // No target path required.
            }
        }
        if (!query.isBlank()) {
            try {
                Queries.parse(query);
            } catch (RuntimeException e) {
                throw new RuntimeConfigurationError(
                        PickleFlowJavaBundle.message("run.config.error.bad.query",
                                e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            }
        }
        if (parallelism < 0) {
            throw new RuntimeConfigurationError(PickleFlowJavaBundle.message("run.config.error.bad.parallelism"));
        }
    }

    @Override
    public @NotNull RunProfileState getState(@NotNull Executor executor,
                                             @NotNull ExecutionEnvironment environment) {
        return new PickleFlowRunProfileState(environment, this);
    }

    @Override
    public @NotNull String suggestedName() {
        return switch (targetKind) {
            case ALL -> "All PickleFlow Features";
            case DIRECTORY -> targetPath.isBlank() ? "PickleFlow Directory" : targetPath;
            case FEATURE_FILE -> targetPath.isBlank() ? "PickleFlow Feature" : targetPath;
            case LINE -> targetPath.isBlank() ? "PickleFlow Scenario" : targetPath + ":" + lineNumber;
            case QUERY -> query.isBlank() ? "PickleFlow Query" : "Query: " + query;
        };
    }

    @Override
    public void readExternal(@NotNull Element element) throws InvalidDataException {
        super.readExternal(element);
        getConfigurationModule().readExternal(element);
        String kindText = JDOMExternalizerUtil.readField(element, FIELD_TARGET_KIND);
        if (kindText != null) {
            try {
                targetKind = PickleFlowRunTargetKind.valueOf(kindText);
            } catch (IllegalArgumentException ignored) {
                targetKind = PickleFlowRunTargetKind.ALL;
            }
        }
        targetPath = nonNull(JDOMExternalizerUtil.readField(element, FIELD_TARGET_PATH));
        lineNumber = parseInt(JDOMExternalizerUtil.readField(element, FIELD_LINE_NUMBER));
        query = nonNull(JDOMExternalizerUtil.readField(element, FIELD_QUERY));
        parallelism = parseInt(JDOMExternalizerUtil.readField(element, FIELD_PARALLELISM));
        vmParameters = nonNull(JDOMExternalizerUtil.readField(element, FIELD_VM_PARAMETERS));
        programParameters = nonNull(JDOMExternalizerUtil.readField(element, FIELD_PROGRAM_PARAMETERS));
        workingDirectory = JDOMExternalizerUtil.readField(element, FIELD_WORKING_DIRECTORY);
        String passParent = JDOMExternalizerUtil.readField(element, FIELD_PASS_PARENT_ENVS);
        passParentEnvs = passParent == null || Boolean.parseBoolean(passParent);
        alternativeJrePath = JDOMExternalizerUtil.readField(element, FIELD_ALT_JRE_PATH);
        alternativeJrePathEnabled = Boolean.parseBoolean(
                JDOMExternalizerUtil.readField(element, FIELD_ALT_JRE_ENABLED));
        String shortenText = JDOMExternalizerUtil.readField(element, FIELD_SHORTEN_CMD);
        if (shortenText != null) {
            try {
                shortenCommandLine = ShortenCommandLine.valueOf(shortenText);
            } catch (IllegalArgumentException ignored) {
                shortenCommandLine = null;
            }
        }
        envs.clear();
        EnvironmentVariablesComponent.readExternal(element, envs);
    }

    @Override
    public void writeExternal(@NotNull Element element) throws WriteExternalException {
        super.writeExternal(element);
        getConfigurationModule().writeExternal(element);
        JDOMExternalizerUtil.writeField(element, FIELD_TARGET_KIND, targetKind.name());
        JDOMExternalizerUtil.writeField(element, FIELD_TARGET_PATH, targetPath);
        JDOMExternalizerUtil.writeField(element, FIELD_LINE_NUMBER, Integer.toString(lineNumber));
        JDOMExternalizerUtil.writeField(element, FIELD_QUERY, query);
        JDOMExternalizerUtil.writeField(element, FIELD_PARALLELISM, Integer.toString(parallelism));
        JDOMExternalizerUtil.writeField(element, FIELD_VM_PARAMETERS, vmParameters);
        JDOMExternalizerUtil.writeField(element, FIELD_PROGRAM_PARAMETERS, programParameters);
        if (workingDirectory != null) {
            JDOMExternalizerUtil.writeField(element, FIELD_WORKING_DIRECTORY, workingDirectory);
        }
        JDOMExternalizerUtil.writeField(element, FIELD_PASS_PARENT_ENVS, Boolean.toString(passParentEnvs));
        if (alternativeJrePath != null) {
            JDOMExternalizerUtil.writeField(element, FIELD_ALT_JRE_PATH, alternativeJrePath);
        }
        JDOMExternalizerUtil.writeField(element, FIELD_ALT_JRE_ENABLED, Boolean.toString(alternativeJrePathEnabled));
        if (shortenCommandLine != null) {
            JDOMExternalizerUtil.writeField(element, FIELD_SHORTEN_CMD, shortenCommandLine.name());
        }
        EnvironmentVariablesComponent.writeExternal(element, envs);
    }

    public @NotNull PickleFlowRunTargetKind getTargetKind() {
        return targetKind;
    }

    public void setTargetKind(@NotNull PickleFlowRunTargetKind targetKind) {
        this.targetKind = targetKind;
    }

    public @NotNull String getTargetPath() {
        return targetPath;
    }

    public void setTargetPath(@NotNull String targetPath) {
        this.targetPath = targetPath;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public void setLineNumber(int lineNumber) {
        this.lineNumber = lineNumber;
    }

    public @NotNull String getQuery() {
        return query;
    }

    public void setQuery(@NotNull String query) {
        this.query = query;
    }

    public int getParallelism() {
        return parallelism;
    }

    public void setParallelism(int parallelism) {
        this.parallelism = parallelism;
    }

    @Override
    public @NotNull String getRunClass() {
        return PickleFlowRunSupport.MAIN_CLASS;
    }

    @Override
    public @Nullable String getPackage() {
        return null;
    }

    @Override
    public void setVMParameters(@Nullable String value) {
        this.vmParameters = value != null ? value : "";
    }

    @Override
    public @NotNull String getVMParameters() {
        return vmParameters;
    }

    @Override
    public boolean isAlternativeJrePathEnabled() {
        return alternativeJrePathEnabled;
    }

    @Override
    public void setAlternativeJrePathEnabled(boolean enabled) {
        this.alternativeJrePathEnabled = enabled;
    }

    @Override
    public @Nullable String getAlternativeJrePath() {
        return alternativeJrePath;
    }

    @Override
    public void setAlternativeJrePath(@Nullable String path) {
        this.alternativeJrePath = path;
    }

    @Override
    public void setProgramParameters(@Nullable String value) {
        this.programParameters = value != null ? value : "";
    }

    @Override
    public @NotNull String getProgramParameters() {
        return programParameters;
    }

    @Override
    public void setWorkingDirectory(@Nullable String value) {
        this.workingDirectory = value;
    }

    @Override
    public @Nullable String getWorkingDirectory() {
        return workingDirectory;
    }

    @Override
    public void setEnvs(@NotNull Map<String, String> envs) {
        this.envs = new LinkedHashMap<>(envs);
    }

    @Override
    public @NotNull Map<String, String> getEnvs() {
        return envs;
    }

    @Override
    public void setPassParentEnvs(boolean passParentEnvs) {
        this.passParentEnvs = passParentEnvs;
    }

    @Override
    public boolean isPassParentEnvs() {
        return passParentEnvs;
    }

    @Override
    public @Nullable ShortenCommandLine getShortenCommandLine() {
        return shortenCommandLine;
    }

    @Override
    public void setShortenCommandLine(@Nullable ShortenCommandLine mode) {
        this.shortenCommandLine = mode;
    }

    private static String nonNull(@Nullable String value) {
        return value != null ? value : "";
    }

    private static int parseInt(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
