package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TableEdits;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Inserts a blank row after the table row under the cursor.
 */
public final class InsertTableRowIntention implements IntentionAction {

    @Override
    public @IntentionName String getText() {
        return ExtendedGherkinBundle.message("intention.insert.table.row");
    }

    @Override
    public @IntentionFamilyName String getFamilyName() {
        return getText();
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, PsiFile file) {
        if (editor == null || !(file instanceof ExtendedGherkinFile)) {
            return false;
        }
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        return TableEdits.insertRowAfter(tree, editor.getCaretModel().getOffset()).isPresent();
    }

    @Override
    public void invoke(Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        Optional<TextEdit> edit = TableEdits.insertRowAfter(tree, editor.getCaretModel().getOffset());
        if (edit.isEmpty()) {
            return;
        }
        Document doc = editor.getDocument();
        TextEdit e = edit.get();
        doc.replaceString(e.offset(), e.end(), e.replacement());
    }

    @Override
    public boolean startInWriteAction() {
        return true;
    }
}
