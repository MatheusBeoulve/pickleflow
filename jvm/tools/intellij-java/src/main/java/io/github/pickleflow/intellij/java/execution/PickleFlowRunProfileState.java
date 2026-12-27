package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.DefaultExecutionResult;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.ExecutionResult;
import com.intellij.execution.Executor;
import com.intellij.execution.configurations.JavaCommandLineState;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.process.OSProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView;
import com.intellij.execution.testframework.ui.BaseTestsOutputConsoleView;
import com.intellij.execution.util.JavaParametersUtil;
import com.intellij.openapi.module.Module;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Launches {@code io.github.pickleflow.runner.PickleFlowMain} with the module's test classpath, switches on the TeamCity
 * reporter the runner carries in {@code pickleflow-reporting}, and attaches an SMTestRunner console.
 */
public final class PickleFlowRunProfileState extends JavaCommandLineState {

    private final PickleFlowRunConfiguration configuration;
    private final @Nullable List<String> explicitTargets;

    /** Creates a run state executing {@code configuration}. */
    public PickleFlowRunProfileState(ExecutionEnvironment environment,
                                     PickleFlowRunConfiguration configuration) {
        this(environment, configuration, null);
    }

    /** Creates a run state executing only {@code explicitTargets} (for rerunning failed scenarios). */
    public PickleFlowRunProfileState(ExecutionEnvironment environment,
                                     PickleFlowRunConfiguration configuration,
                                     @Nullable List<String> explicitTargets) {
        super(environment);
        this.configuration = configuration;
        this.explicitTargets = explicitTargets != null ? List.copyOf(explicitTargets) : null;
    }

    @Override
    protected JavaParameters createJavaParameters() throws ExecutionException {
        JavaParameters params = new JavaParameters();
        params.setUseClasspathJar(true);

        Module module = configuration.getConfigurationModule().getModule();
        if (module == null) {
            throw new ExecutionException("No module configured for PickleFlow run configuration");
        }
        String jrePath = configuration.isAlternativeJrePathEnabled()
                ? configuration.getAlternativeJrePath()
                : null;
        JavaParametersUtil.configureModule(module, params, JavaParameters.JDK_AND_CLASSES_AND_TESTS, jrePath);
        JavaParametersUtil.configureConfiguration(params, configuration);

        params.setMainClass(PickleFlowRunSupport.MAIN_CLASS);
        params.getVMParametersList().add("-Dpickleflow.reporting.teamcity.enabled=true");
        // steps, and arounds unless the user hid them, as nodes of the test tree: TeamCity CI keeps scenarios as its
        // tests
        params.getVMParametersList().add("-Dpickleflow.reporting.teamcity.detail="
                + PickleFlowTestTreeSettings.getInstance().teamCityDetail());
        params.getVMParametersList().add("-Dpickleflow.reporting.console.enabled=false");

        if (explicitTargets != null && !explicitTargets.isEmpty()) {
            for (String target : explicitTargets) {
                params.getProgramParametersList().add("--select");
                params.getProgramParametersList().add(target);
            }
        } else {
            appendConfiguredTargets(params);
        }

        if (!configuration.getQuery().isBlank()) {
            params.getProgramParametersList().add("--query");
            params.getProgramParametersList().add(configuration.getQuery());
        }
        int parallelism = configuration.getParallelism() > 0
                ? configuration.getParallelism()
                : PickleFlowTestTreeSettings.getInstance().defaultParallelism();
        if (parallelism > 0) {
            params.getProgramParametersList().add("--parallelism");
            params.getProgramParametersList().add(Integer.toString(parallelism));
        }
        return params;
    }

    @Override
    public ExecutionResult execute(Executor executor,
                                            ProgramRunner<?> runner) throws ExecutionException {
        OSProcessHandler processHandler = startProcess();
        SMTRunnerConsoleProperties properties = new PickleFlowConsoleProperties(configuration, executor);
        BaseTestsOutputConsoleView console =
                SMTestRunnerConnectionUtil.createAndAttachConsole("PickleFlow", processHandler, properties);
        if (console instanceof SMTRunnerConsoleView view) {
            FailedPathsExpansion.install(view.getResultsViewer());
        }
        return new DefaultExecutionResult(console, processHandler, createActions(console, processHandler, executor));
    }

    private void appendConfiguredTargets(JavaParameters params) {
        switch (configuration.getTargetKind()) {
            case DIRECTORY, FEATURE_FILE -> {
                if (!configuration.getTargetPath().isBlank()) {
                    params.getProgramParametersList().add("--select");
                    params.getProgramParametersList().add(configuration.getTargetPath());
                }
            }
            case LINE -> {
                if (!configuration.getTargetPath().isBlank() && configuration.getLineNumber() > 0) {
                    params.getProgramParametersList().add("--select");
                    params.getProgramParametersList().add(
                            configuration.getTargetPath() + ":" + configuration.getLineNumber());
                }
            }
            case ALL, QUERY -> {
                // Discover all (optionally filtered by --query).
            }
        }
    }
}
