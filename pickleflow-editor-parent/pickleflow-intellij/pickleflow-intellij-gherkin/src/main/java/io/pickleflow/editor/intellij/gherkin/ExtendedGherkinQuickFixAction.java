package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Wraps a data-driven {@link QuickFixes.Fix} as a native IntelliJ {@link IntentionAction}. Its edits are offsets into
 * the text it was computed from, so it is only available while the document still holds that text.
 */
public final class ExtendedGherkinQuickFixAction implements IntentionAction {

    private final QuickFixes.Fix fix;
    private final CharSequence analyzedText;

    /**
     * @param fix          the fix
     * @param analyzedText the text the fix's edits were computed against
     */
    public ExtendedGherkinQuickFixAction(@NotNull QuickFixes.Fix fix, @NotNull CharSequence analyzedText) {
        this.fix = fix;
        this.analyzedText = analyzedText;
    }

    @Override
    public @IntentionName @NotNull String getText() {
        return fix.title();
    }

    @Override
    public @NotNull @IntentionFamilyName String getFamilyName() {
        return "Extended Gherkin";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        return editor != null && file instanceof ExtendedGherkinFile
                && StringUtil.equals(editor.getDocument().getImmutableCharSequence(), analyzedText);
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        Document document = editor.getDocument();
        if (!StringUtil.equals(document.getImmutableCharSequence(), analyzedText)) {
            return;
        }
        List<TextEdit> edits = new ArrayList<>(fix.edits());
        edits.sort(Comparator.comparingInt(TextEdit::offset).reversed());
        for (TextEdit edit : edits) {
            document.replaceString(edit.offset(), edit.end(), edit.replacement());
        }
    }

    @Override
    public boolean startInWriteAction() {
        return true;
    }
}
