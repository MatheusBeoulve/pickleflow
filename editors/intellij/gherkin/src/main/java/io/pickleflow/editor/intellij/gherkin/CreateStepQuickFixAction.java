package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.StepSnippets;
import org.jetbrains.annotations.NotNull;

/**
 * Intention quick fix shown on {@code STEP_UNIMPLEMENTED} diagnostics to generate a step definition via a contributed
 * {@link GherkinStepCreator}.
 */
public final class CreateStepQuickFixAction implements IntentionAction {

    private final GherkinStepCreator creator;
    private final StepSnippets.Skeleton skeleton;

    public CreateStepQuickFixAction(@NotNull GherkinStepCreator creator, @NotNull StepSnippets.Skeleton skeleton) {
        this.creator = creator;
        this.skeleton = skeleton;
    }

    @Override
    public @IntentionName @NotNull String getText() {
        return ExtendedGherkinBundle.message("fix.create.step", skeleton.pattern());
    }

    @Override
    public @NotNull @IntentionFamilyName String getFamilyName() {
        return ExtendedGherkinBundle.message("fix.family.create.step");
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        return editor != null && file instanceof ExtendedGherkinFile
                && creator.isAvailable(project, file, skeleton);
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        creator.createStep(project, file, editor, skeleton);
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
