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
import org.jspecify.annotations.Nullable;

/**
 * Removes an annotation the glue rules find where it does nothing: a {@code @Where} on glue it cannot narrow
 * ({@code FILTER_NOT_APPLICABLE}), an annotation of a framework on glue it does not make
 * ({@code UNSUPPORTED_ANNOTATION_ON_GLUE}), or one the scenario context reads only on the class it is made with
 * ({@code EXCLUSIVE_ANNOTATION_MISPLACED}). Its text goes, its line too when nothing else is on it, and its import
 * when nothing else uses it, in Java, Kotlin and Groovy alike.
 */
final class RemoveAnnotationFix implements IntentionAction {

    private final SmartPsiElementPointer<PsiElement> annotation;
    private final String qualifiedName;

    /**
     * @param annotation    the annotation as written
     * @param qualifiedName its class's qualified name
     */
    RemoveAnnotationFix(PsiElement annotation, String qualifiedName) {
        this.annotation = SmartPointerManager.createPointer(annotation);
        this.qualifiedName = qualifiedName;
    }

    @Override
    public String getText() {
        return PickleFlowJavaBundle.message("fix.remove.annotation", GlueSourceText.simpleName(qualifiedName));
    }

    @Override
    public String getFamilyName() {
        return PickleFlowJavaBundle.message("fix.remove.annotation.family");
    }

    @Override
    public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement element = annotation.getElement();
        // a read-only file is made writable when it is applied
        return element != null && element.isValid()
                && GlueSourceText.Language.of(element.getContainingFile()) != null;
    }

    @Override
    public @Nullable PsiElement getElementToMakeWritable(PsiFile currentFile) {
        return annotation.getElement();
    }

    @Override
    public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        PsiElement element = annotation.getElement();
        if (element == null || !FileModificationService.getInstance().preparePsiElementForWrite(element)) {
            return;
        }
        WriteCommandAction.writeCommandAction(project, element.getContainingFile())
                .withName(getText())
                .run(() -> apply(element));
    }

    private void apply(PsiElement element) {
        PsiFile file = element.getContainingFile();
        Document document = GlueSourceText.editableDocument(file);
        if (document == null) {
            return;
        }
        CharSequence text = document.getCharsSequence();
        int start = element.getTextRange().getStartOffset();
        int end = element.getTextRange().getEndOffset();
        int lineStart = start;
        while (lineStart > 0 && isBlank(text.charAt(lineStart - 1))) {
            lineStart--;
        }
        int after = end;
        while (after < text.length() && isBlank(text.charAt(after))) {
            after++;
        }
        boolean ownLine = (lineStart == 0 || text.charAt(lineStart - 1) == '\n')
                && (after == text.length() || text.charAt(after) == '\n');
        if (ownLine) {
            // the whole line, its line break included
            document.deleteString(lineStart, Math.min(after + 1, text.length()));
        } else {
            // the annotation and the blanks after it, as on `@Where("@db") void wrap()`
            document.deleteString(start, after);
        }
        GlueSourceText.removeImportIfUnused(document, qualifiedName);
        GlueSourceText.commit(file);
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }
}
