package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.TestStateStorage;
import com.intellij.execution.lineMarker.ExecutorAction;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.ui.AnimatedIcon;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.intellij.java.PickleFlowJavaBundle;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import java.time.Instant;

/**
 * Adds Run/Debug gutter icons on Extended Gherkin {@code Feature}, {@code Rule}, {@code Scenario},
 * {@code Scenario Outline}, and {@code Examples} keyword leaf tokens and on the data rows of {@code Examples} tables
 * (the last two each optional in {@link PickleFlowTestTreeSettings}), showing the node's state: running while a run
 * runs it, then how it finished, a failed assertion apart from an error, and after the run how it last finished.
 *
 * <p>A state is shown only while it is still the line's: one from a run of this session while the line reads as it did
 * when it ran, and one IntelliJ stored, which keeps no text, while the file is unchanged since it was stored. So a line
 * moved or edited after its run shows no state, not the state of what was there before.</p>
 */
public final class PickleFlowRunLineMarkerContributor extends RunLineMarkerContributor {

    @Override
    public @Nullable Info getInfo(PsiElement element) {
        boolean row = PickleFlowRunSupport.isExamplesRowStart(element);
        if (!row && !PickleFlowRunSupport.isRunnableKeywordToken(element)) {
            return null;
        }
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        if (row ? !settings.examplesRowRunIcons()
                : !settings.examplesRunIcon() && element.getNode().getElementType()
                        .equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.EXAMPLES_KEYWORD))) {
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
        String url = PickleFlowRunSupport.testStateUrl(target.resourcePath(), target.stateLine());
        boolean scenario = row || element.getNode().getElementType()
                .equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_KEYWORD));
        return new Info(
                icon(state(file, url, target.stateLine()), !scenario),
                ExecutorAction.getActions(),
                psi -> PickleFlowJavaBundle.message("run.config.tooltip.run", target.displayName()));
    }

    /** The state the node at {@code url}, on 1-based {@code line} of {@code file}, still shows, or {@code null}. */
    private static @Nullable RunState state(PsiFile file, String url, int line) {
        PickleFlowLiveTestStates.Live live = PickleFlowLiveTestStates.getInstance(file.getProject()).live(url);
        if (live != null) {
            Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
            return document == null || live.isOf(PickleFlowRunSupport.lineText(document, line)) ? live.state() : null;
        }
        TestStateStorage.Record record = TestStateStorage.getInstance(file.getProject()).getState(url);
        VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
        if (record == null || virtualFile == null || FileDocumentManager.getInstance().isFileModified(virtualFile)
                || Instant.ofEpochMilli(virtualFile.getTimeStamp()).isAfter(record.date.toInstant())) {
            return null;
        }
        return RunState.ofMagnitude(record.magnitude);
    }

    /**
     * The gutter icon of a node in {@code state}: running, a failed assertion yellow, an error red, passed green, and
     * otherwise the run icon, doubled on a node holding scenarios ({@code container}).
     */
    static Icon icon(@Nullable RunState state, boolean container) {
        if (state != null) {
            switch (state) {
                case RUNNING -> {
                    return AnimatedIcon.Default.INSTANCE;
                }
                case ERROR -> {
                    return AllIcons.RunConfigurations.TestState.Red2;
                }
                case FAILED -> {
                    return AllIcons.RunConfigurations.TestState.Yellow2;
                }
                case PASSED -> {
                    return AllIcons.RunConfigurations.TestState.Green2;
                }
                case NONE -> {
                    // skipped, ignored, not run or stopped: no result to show
                }
            }
        }
        return container ? AllIcons.RunConfigurations.TestState.Run_run : AllIcons.RunConfigurations.TestState.Run;
    }
}
