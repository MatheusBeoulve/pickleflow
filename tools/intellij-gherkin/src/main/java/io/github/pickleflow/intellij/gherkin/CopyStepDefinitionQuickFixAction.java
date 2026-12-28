package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.intellij.gherkin.api.GherkinStepSnippet;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jspecify.annotations.Nullable;

import java.awt.datatransfer.StringSelection;

/**
 * Intention quick fix shown on {@code STEP_UNIMPLEMENTED} diagnostics: copies the step definition a contributed
 * {@link GherkinStepSnippet} writes to the clipboard, for the user to paste where it belongs, and says so in a hint.
 * Its preview shows what it copies.
 */
public final class CopyStepDefinitionQuickFixAction implements IntentionAction {

    private final GherkinStepSnippet snippets;
    private final StepSnippets.Skeleton skeleton;

    public CopyStepDefinitionQuickFixAction(GherkinStepSnippet snippets, StepSnippets.Skeleton skeleton) {
        this.snippets = snippets;
        this.skeleton = skeleton;
    }

    @Override
    public @IntentionName String getText() {
        return ExtendedGherkinBundle.message("fix.copy.step", skeleton.pattern());
    }

    @Override
    public @IntentionFamilyName String getFamilyName() {
        return ExtendedGherkinBundle.message("fix.family.copy.step");
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, PsiFile file) {
        return file instanceof ExtendedGherkinFile && snippets.isAvailable(project, file, skeleton);
    }

    @Override
    public void invoke(Project project, @Nullable Editor editor, PsiFile file) {
        String snippet = snippets.snippet(project, file, skeleton);
        if (snippet == null) {
            return;
        }
        CopyPasteManager.getInstance().setContents(new StringSelection(snippet));
        if (editor != null) {
            HintManager.getInstance().showInformationHint(editor, ExtendedGherkinBundle.message("step.copied"));
        }
    }

    /** What is copied, never copying it: the preview is computed apart from the action. */
    @Override
    public IntentionPreviewInfo generatePreview(Project project, Editor editor, PsiFile file) {
        String snippet = snippets.snippet(project, file, skeleton);
        return snippet == null ? IntentionPreviewInfo.EMPTY
                : new IntentionPreviewInfo.Html(HtmlChunk.tag("pre").addText(snippet));
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
