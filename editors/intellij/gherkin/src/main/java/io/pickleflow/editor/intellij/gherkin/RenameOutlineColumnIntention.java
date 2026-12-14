package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.refactoring.rename.PsiElementRenameHandler;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Renames the Examples column at the caret, from its header cell or from a {@code <column>} naming it, with the
 * IDE's rename refactoring, as Shift+F6 there does: the header and every {@code <column>} of its outline follow.
 */
public final class RenameOutlineColumnIntention implements IntentionAction {

    @SuppressWarnings("DialogTitleCapitalization") // Scenario Outline is a Gherkin keyword
    @Override
    public @IntentionName @NotNull String getText() {
        return ExtendedGherkinBundle.message("intention.rename.outline.column");
    }

    @SuppressWarnings("DialogTitleCapitalization") // delegates to getText() whose Gherkin keyword is capitalized
    @Override
    public @NotNull @IntentionFamilyName String getFamilyName() {
        return getText();
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        return editor != null && file instanceof ExtendedGherkinFile && column(editor, file) != null;
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) {
        ExtendedGherkinColumnElement column = column(editor, file);
        if (column != null) {
            PsiElementRenameHandler.invoke(column, project, column, editor);
        }
    }

    /** @return the column declared at the caret, or named there by a {@code <column>}; {@code null} for none */
    private static @Nullable ExtendedGherkinColumnElement column(Editor editor, PsiFile file) {
        int offset = editor.getCaretModel().getOffset();
        for (int at : new int[] {offset, offset - 1}) {
            if (at < 0) {
                continue;
            }
            if (file.findElementAt(at) instanceof ExtendedGherkinColumnElement column) {
                return column;
            }
            PsiReference reference = file.findReferenceAt(at);
            PsiElement target = reference != null ? reference.resolve() : null;
            if (target instanceof ExtendedGherkinColumnElement column) {
                return column;
            }
        }
        return null;
    }

    /** The rename refactoring runs its own commands. */
    @Override
    public boolean startInWriteAction() {
        return false;
    }

    /** The refactoring asks for the new name, which a preview cannot. */
    @Override
    public @NotNull IntentionPreviewInfo generatePreview(@NotNull Project project, @NotNull Editor editor,
                                                         @NotNull PsiFile file) {
        return IntentionPreviewInfo.EMPTY;
    }
}
