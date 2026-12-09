package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.AbstractElementManipulator;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;
import org.jetbrains.annotations.NotNull;

/**
 * Changes part of a tag, such as its name or an attribute's name, through the PSI, so that renaming a tag's
 * declaration renames it in the feature with undo, preview and the other references of the file kept valid.
 *
 * <p>The tag is reparsed in a copy of its whole file, so that it is read as its file reads it (its dialect, its
 * {@code # extended:} header); an edit that would not leave one tag in its place is refused.</p>
 */
public final class ExtendedGherkinTagManipulator extends AbstractElementManipulator<ExtendedGherkinTagElement> {

    @Override
    public ExtendedGherkinTagElement handleContentChange(@NotNull ExtendedGherkinTagElement element,
                                                        @NotNull TextRange range,
                                                        @NotNull String newContent)
            throws IncorrectOperationException {
        PsiFile file = element.getContainingFile();
        int start = element.getTextRange().getStartOffset();
        String tag = range.replace(element.getText(), newContent);
        String text = file.getText();
        String updated = text.substring(0, start) + tag + text.substring(element.getTextRange().getEndOffset());
        PsiFile copy = PsiFileFactory.getInstance(element.getProject())
                .createFileFromText(file.getName(), ExtendedGherkinLanguage.INSTANCE, updated);
        ExtendedGherkinTagElement replacement = PsiTreeUtil.getParentOfType(
                copy.findElementAt(start), ExtendedGherkinTagElement.class, false);
        if (replacement == null || replacement.getTextRange().getStartOffset() != start
                || !replacement.getText().equals(tag)) {
            throw new IncorrectOperationException("'" + tag + "' is not one tag");
        }
        return (ExtendedGherkinTagElement) element.replace(replacement);
    }
}
