package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.util.text.EditDistance;
import io.github.pickleflow.glue.rules.GlueReader;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

/**
 * Replaces the scope an {@code @Around} names, which no node opens ({@code HOOK_SCOPE_UNKNOWN}), with one of the
 * scopes the rules know: the literal it is written as becomes the scope's, in the language of its file.
 */
final class HookScopeFix implements IntentionAction {

    private final SmartPsiElementPointer<PsiElement> literal;
    private final String scope;

    private HookScopeFix(SmartPsiElementPointer<PsiElement> literal, String scope) {
        this.literal = literal;
        this.scope = scope;
    }

    /**
     * @param literal the string literal the unknown scope is written as
     * @param written the unknown scope
     * @return a fix for each scope the rules know, the one closest to {@code written} first
     */
    static List<IntentionAction> all(PsiElement literal, String written) {
        SmartPsiElementPointer<PsiElement> pointer = SmartPointerManager.createPointer(literal);
        return GlueReader.SCOPES.stream()
                .sorted(Comparator.comparingInt((String scope) -> EditDistance.levenshtein(written, scope, false))
                        .thenComparing(Comparator.naturalOrder()))
                .<IntentionAction>map(scope -> new HookScopeFix(pointer, scope))
                .toList();
    }

    @Override
    public String getText() {
        return PickleFlowJavaBundle.message("fix.hook.scope", scope);
    }

    @Override
    public String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.hook.scope.family");
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement element = literal.getElement();
        // a read-only file is made writable when it is applied
        return element != null && element.isValid()
                && GlueSourceText.Language.of(element.getContainingFile()) != null;
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        return literal.getElement();
    }

    @Override
    @SuppressWarnings("DialogTitleCapitalization") // intention action text uses sentence case
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement element = literal.getElement();
        if (element == null || !FileModificationService.getInstance().preparePsiElementForWrite(element)) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, element.getContainingFile())
                .withName(getText())
                .run(() -> apply(element));
    }

    private void apply(PsiElement element) {
        PsiFile file = element.getContainingFile();
        GlueSourceText.Language language = GlueSourceText.Language.of(file);
        Document document = GlueSourceText.editableDocument(file);
        if (language == null || document == null) {
            return;
        }
        document.replaceString(element.getTextRange().getStartOffset(), element.getTextRange().getEndOffset(),
                language.literal(scope));
        GlueSourceText.commit(file);
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
