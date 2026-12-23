package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import org.jspecify.annotations.Nullable;

/**
 * Intention quick fix shown on {@code STEP_UNIMPLEMENTED} diagnostics to generate a step definition via a contributed
 * {@link GherkinStepCreator}.
 */
public final class CreateStepQuickFixAction implements IntentionAction {

    private final GherkinStepCreator creator;
    private final StepSnippets.Skeleton skeleton;

    public CreateStepQuickFixAction(GherkinStepCreator creator, StepSnippets.Skeleton skeleton) {
        this.creator = creator;
        this.skeleton = skeleton;
    }

    @Override
    public @IntentionName String getText() {
        return ExtendedGherkinBundle.message("fix.create.step", skeleton.pattern());
    }

    @Override
    public @IntentionFamilyName String getFamilyName() {
        return ExtendedGherkinBundle.message("fix.family.create.step");
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, PsiFile file) {
        return editor != null && file instanceof ExtendedGherkinFile
                && creator.isAvailable(project, file, skeleton);
    }

    @Override
    public void invoke(Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        creator.createStep(project, file, editor, skeleton);
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
