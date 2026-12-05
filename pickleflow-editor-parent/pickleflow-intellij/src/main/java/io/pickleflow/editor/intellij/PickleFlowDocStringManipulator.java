package io.pickleflow.editor.intellij;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.AbstractElementManipulator;
import com.intellij.psi.PsiElement;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

/**
 * Updates DocString text in place when IntelliJ applies edits inside an injected fragment.
 */
public final class PickleFlowDocStringManipulator extends AbstractElementManipulator<PickleFlowDocStringElement> {

    @Override
    public PickleFlowDocStringElement handleContentChange(@NotNull PickleFlowDocStringElement element,
                                                          @NotNull TextRange range,
                                                          @NotNull String newContent)
            throws IncorrectOperationException {
        PsiElement child = element.getFirstChild();
        if (child instanceof LeafPsiElement leaf) {
            String full = element.getText();
            String updated = full.substring(0, range.getStartOffset()) + newContent + full.substring(range.getEndOffset());
            leaf.replaceWithText(updated);
        }
        return element;
    }

    @Override
    public @NotNull TextRange getRangeInElement(@NotNull PickleFlowDocStringElement element) {
        TextRange range = element.contentTextRange();
        return range != null ? range : TextRange.EMPTY_RANGE;
    }
}
