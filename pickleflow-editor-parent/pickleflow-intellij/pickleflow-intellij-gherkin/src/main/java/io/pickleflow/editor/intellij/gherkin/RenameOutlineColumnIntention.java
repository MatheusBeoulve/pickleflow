package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Renames a Scenario Outline column header and every {@code <placeholder>} referencing it across the outline.
 */
public final class RenameOutlineColumnIntention implements IntentionAction {

    @Override
    public @IntentionName @NotNull String getText() {
        return ExtendedGherkinBundle.message("intention.rename.outline.column");
    }

    @Override
    public @NotNull @IntentionFamilyName String getFamilyName() {
        return getText();
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        if (editor == null || !(file instanceof ExtendedGherkinFile)) {
            return false;
        }
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        return ScenarioOutlines.referencesAt(tree, editor.getCaretModel().getOffset()).isPresent();
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        int offset = editor.getCaretModel().getOffset();
        Optional<ScenarioOutlines.PlaceholderReferences> refs = ScenarioOutlines.referencesAt(tree, offset);
        if (refs.isEmpty()) {
            return;
        }
        String newName = Messages.showInputDialog(project,
                ExtendedGherkinBundle.message("intention.rename.outline.column.prompt", refs.get().name()),
                ExtendedGherkinBundle.message("intention.rename.outline.column.title"),
                Messages.getQuestionIcon(),
                refs.get().name(),
                null);
        if (newName == null || newName.isBlank() || newName.strip().equals(refs.get().name())) {
            return;
        }
        applyRename(project, editor.getDocument(), refs.get(), newName);
    }

    /**
     * Applies outline column rename edits directly inside a write command action (also usable by tests).
     */
    public static void applyRename(@NotNull Project project,
                                   @NotNull Document document,
                                   @NotNull ScenarioOutlines.PlaceholderReferences references,
                                   @NotNull String newName) {
        List<TextEdit> edits = new ArrayList<>(references.renameEdits(newName));
        edits.sort(Comparator.comparingInt(TextEdit::offset).reversed());
        WriteCommandAction.runWriteCommandAction(project,
                ExtendedGherkinBundle.message("intention.rename.outline.column.title"), null, () -> {
            for (TextEdit edit : edits) {
                document.replaceString(edit.offset(), edit.end(), edit.replacement());
            }
        });
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    /** It asks for the new name, which a preview cannot. */
    @Override
    public @NotNull IntentionPreviewInfo generatePreview(@NotNull Project project, @NotNull Editor editor,
                                                         @NotNull PsiFile file) {
        return IntentionPreviewInfo.EMPTY;
    }
}
