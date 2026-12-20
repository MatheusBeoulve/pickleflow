package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.actions.LazyRunConfigurationProducer;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.util.Ref;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;

/**
 * Produces {@link PickleFlowRunConfiguration} instances from Extended Gherkin files, features, rules, outlines,
 * examples tables, example rows, and directories containing {@code .feature} files.
 */
public final class PickleFlowRunConfigurationProducer extends LazyRunConfigurationProducer<PickleFlowRunConfiguration> {

    @Override
    public @NotNull ConfigurationFactory getConfigurationFactory() {
        return PickleFlowRunConfigurationType.getInstance().getConfigurationFactories()[0];
    }

    @Override
    protected boolean setupConfigurationFromContext(@NotNull PickleFlowRunConfiguration configuration,
                                                    @NotNull ConfigurationContext context,
                                                    @NotNull Ref<PsiElement> sourceElement) {
        PsiElement element = context.getPsiLocation();
        Module module = context.getModule();
        if (element == null || module == null || !PickleFlowRunSupport.hasMainClass(module)) {
            return false;
        }
        if (element instanceof PsiDirectory directory) {
            VirtualFile dirVf = directory.getVirtualFile();
            if (!PickleFlowRunSupport.containsFeatureFile(dirVf)) {
                return false;
            }
            String path = PickleFlowRunSupport.resourcePath(element.getProject(), dirVf);
            if (path == null) {
                return false;
            }
            configuration.setModule(module);
            configuration.setTargetKind(PickleFlowRunTargetKind.DIRECTORY);
            configuration.setTargetPath(path);
            configuration.setLineNumber(0);
            configuration.setName(path);
            return true;
        }
        PickleFlowRunSupport.ResolvedTarget target = PickleFlowRunSupport.resolveTarget(element);
        if (target == null) {
            return false;
        }
        configuration.setModule(module);
        configuration.setTargetKind(target.kind());
        configuration.setTargetPath(target.resourcePath());
        configuration.setLineNumber(target.line());
        configuration.setName(target.displayName());
        return true;
    }

    @Override
    public boolean isConfigurationFromContext(@NotNull PickleFlowRunConfiguration configuration,
                                              @NotNull ConfigurationContext context) {
        PsiElement element = context.getPsiLocation();
        Module module = context.getModule();
        if (element == null || module == null) {
            return false;
        }
        if (!module.equals(configuration.getConfigurationModule().getModule())) {
            return false;
        }
        if (element instanceof PsiDirectory directory) {
            String path = PickleFlowRunSupport.resourcePath(element.getProject(), directory.getVirtualFile());
            return path != null
                    && configuration.getTargetKind() == PickleFlowRunTargetKind.DIRECTORY
                    && path.equals(configuration.getTargetPath());
        }
        PickleFlowRunSupport.ResolvedTarget target = PickleFlowRunSupport.resolveTarget(element);
        if (target == null) {
            return false;
        }
        return configuration.getTargetKind() == target.kind()
                && configuration.getTargetPath().equals(target.resourcePath())
                && configuration.getLineNumber() == target.line();
    }
}
