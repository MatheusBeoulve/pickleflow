package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.TestStateStorage;
import com.intellij.execution.lineMarker.ExecutorAction;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.execution.testframework.TestIconMapper;
import com.intellij.execution.testframework.sm.runner.states.TestStateInfo;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.ui.AnimatedIcon;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.intellij.java.PickleFlowJavaBundle;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;

/**
 * Adds Run/Debug gutter icons on Extended Gherkin {@code Feature}, {@code Rule}, {@code Scenario},
 * {@code Scenario Outline}, and {@code Examples} keyword leaf tokens, showing the node's state: running while a run
 * runs it, then how it finished, a failed assertion apart from an error, and after the run how it last finished.
 */
public final class PickleFlowRunLineMarkerContributor extends RunLineMarkerContributor {

    @Override
    public @Nullable Info getInfo(PsiElement element) {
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
        TestStateInfo.Magnitude state = PickleFlowLiveTestStates.getInstance(file.getProject()).state(url);
        if (state == null) {
            TestStateStorage.Record record = TestStateStorage.getInstance(file.getProject()).getState(url);
            state = record == null ? null : TestIconMapper.getMagnitude(record.magnitude);
        }
        boolean scenario = element.getNode().getElementType()
                .equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_KEYWORD));
        return new Info(
                icon(state, !scenario),
                ExecutorAction.getActions(),
                psi -> PickleFlowJavaBundle.message("run.config.tooltip.run", target.displayName()));
    }

    /**
     * The gutter icon of a node in {@code state}: running, a failed assertion yellow, an error red, passed green, and
     * otherwise the run icon, doubled on a node holding scenarios ({@code container}).
     */
    static Icon icon(TestStateInfo.@Nullable Magnitude state, boolean container) {
        if (state != null) {
            switch (state) {
                case RUNNING_INDEX -> {
                    return AnimatedIcon.Default.INSTANCE;
                }
                case ERROR_INDEX -> {
                    return AllIcons.RunConfigurations.TestState.Red2;
                }
                case FAILED_INDEX -> {
                    return AllIcons.RunConfigurations.TestState.Yellow2;
                }
                case PASSED_INDEX, COMPLETE_INDEX -> {
                    return AllIcons.RunConfigurations.TestState.Green2;
                }
                default -> {
                    // skipped, ignored, not run or stopped: no result to show
                }
            }
        }
        return container ? AllIcons.RunConfigurations.TestState.Run_run : AllIcons.RunConfigurations.TestState.Run;
    }
}
