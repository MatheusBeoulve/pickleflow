package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.TestStateStorage;
import com.intellij.execution.lineMarker.ExecutorAction;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.java.PickleFlowJavaBundle;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Adds Run/Debug gutter icons with last-known test state on Extended Gherkin {@code Feature}, {@code Rule},
 * {@code Scenario}, {@code Scenario Outline}, and {@code Examples} keyword leaf tokens.
 */
public final class PickleFlowRunLineMarkerContributor extends RunLineMarkerContributor {

    @Override
    public @Nullable Info getInfo(@NotNull PsiElement element) {
        if (!PickleFlowRunSupport.isRunnableKeywordToken(element)) {
            return null;
        }
        PsiFile file = element.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile) || DumbService.isDumb(file.getProject())) {
            return null;
        }
        Module module = ModuleUtilCore.findModuleForFile(file.getOriginalFile());
        if (module == null || !PickleFlowRunSupport.hasMainClass(module)) {
            return null;
        }
        PickleFlowRunSupport.ResolvedTarget target = PickleFlowRunSupport.resolveTarget(element);
        if (target == null) {
            return null;
        }
        String url = PickleFlowRunSupport.testStateUrl(target.resourcePath(), target.line());
        TestStateStorage.Record record = TestStateStorage.getInstance(file.getProject()).getState(url);
        Icon icon = getTestStateIcon(record, target.line() == 0);
        return new Info(
                icon,
                ExecutorAction.getActions(),
                psi -> PickleFlowJavaBundle.message("run.config.tooltip.run", target.displayName()));
    }
}
