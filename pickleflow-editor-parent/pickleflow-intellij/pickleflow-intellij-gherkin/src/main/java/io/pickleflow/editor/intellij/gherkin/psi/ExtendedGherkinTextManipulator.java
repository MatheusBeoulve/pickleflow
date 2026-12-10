package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.AbstractElementManipulator;
import com.intellij.psi.PsiElement;
import com.intellij.psi.impl.source.tree.LeafElement;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

/**
 * Replaces a part of a step or of a token that refers to something, such as a {@code <column>} outline parameter, by
 * replacing the text of the one token holding it: the element itself stays, so the other references in it stay valid
 * while a rename goes through them.
 */
public final class ExtendedGherkinTextManipulator extends AbstractElementManipulator<PsiElement> {

    @Override
    public PsiElement handleContentChange(@NotNull PsiElement element, @NotNull TextRange range,
                                          @NotNull String newContent) throws IncorrectOperationException {
        PsiElement leaf = element.getFirstChild() == null ? element : element.findElementAt(range.getStartOffset());
        if (!(leaf instanceof LeafElement token)) {
            throw new IncorrectOperationException("No token at " + range + " of " + element);
        }
        TextRange inLeaf = range.shiftLeft(leaf.getTextRange().getStartOffset()
                - element.getTextRange().getStartOffset());
        if (inLeaf.getStartOffset() < 0 || inLeaf.getEndOffset() > leaf.getTextLength()) {
            throw new IncorrectOperationException(range + " is not within one token of " + element);
        }
        token.replaceWithText(inLeaf.replace(leaf.getText(), newContent));
        return element;
    }
}
