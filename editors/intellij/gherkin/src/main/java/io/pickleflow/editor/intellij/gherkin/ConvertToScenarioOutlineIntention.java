package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Converts the regular Scenario under the cursor into a Scenario Outline with an {@code Examples:} block.
 */
public final class ConvertToScenarioOutlineIntention implements IntentionAction {

    @SuppressWarnings("DialogTitleCapitalization") // Scenario and Scenario Outline are Gherkin keywords
    @Override
    public @IntentionName @NotNull String getText() {
        return ExtendedGherkinBundle.message("intention.convert.to.outline");
    }

    @SuppressWarnings("DialogTitleCapitalization") // delegates to getText() whose Gherkin keywords are capitalized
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
        return TableEdits.convertToOutline(tree, editor.getCaretModel().getOffset()).isPresent();
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        Optional<TextEdit> edit = TableEdits.convertToOutline(tree, editor.getCaretModel().getOffset());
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
