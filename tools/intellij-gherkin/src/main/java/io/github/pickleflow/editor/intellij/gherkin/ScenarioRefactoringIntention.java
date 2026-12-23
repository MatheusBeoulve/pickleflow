package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.gherkin.syntax.ScenarioRefactorings;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * An intention making one of the {@link ScenarioRefactorings} at the caret: offered where it applies, and applying
 * its edits as one change.
 */
abstract class ScenarioRefactoringIntention implements IntentionAction {

    private final String textKey;

    ScenarioRefactoringIntention(String textKey) {
        this.textKey = textKey;
    }

    /**
     * @param tree   the feature's syntax tree
     * @param offset the caret's offset
     * @return the refactoring's edits there, or none
     */
    abstract List<TextEdit> edits(SyntaxTree tree, int offset);

    @Override
    public @IntentionName String getText() {
        return ExtendedGherkinBundle.message(textKey);
    }

    @Override
    public @IntentionFamilyName String getFamilyName() {
        return getText();
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, PsiFile file) {
        return editor != null && file instanceof ExtendedGherkinFile && !edits(project, editor).isEmpty();
    }

    @Override
    public void invoke(Project project, Editor editor, PsiFile file) {
        List<TextEdit> edits = new ArrayList<>(edits(project, editor));
        // from the end, so each edit's offsets still hold
        edits.sort(Comparator.comparingInt(TextEdit::offset).reversed());
        Document document = editor.getDocument();
        for (TextEdit edit : edits) {
            document.replaceString(edit.offset(), edit.end(), edit.replacement());
        }
    }

    @Override
    public boolean startInWriteAction() {
        return true;
    }

    private List<TextEdit> edits(Project project, Editor editor) {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(
                editor.getDocument().getCharsSequence(), project);
        return edits(tree, editor.getCaretModel().getOffset());
    }
}
