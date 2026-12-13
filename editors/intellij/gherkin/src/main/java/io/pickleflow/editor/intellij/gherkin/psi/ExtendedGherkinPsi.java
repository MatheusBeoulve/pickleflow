package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.gherkin.syntax.NodeKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Finds the PSI of syntax nodes: every composite PSI element is one {@link io.pickleflow.gherkin.syntax.SyntaxNode},
 * spanning its range exactly.
 */
public final class ExtendedGherkinPsi {

    private ExtendedGherkinPsi() {}

    /**
     * @param element a PSI element
     * @return the kind of syntax node it is, or {@code null} if it is none, such as a token
     */
    public static @Nullable NodeKind kind(@Nullable PsiElement element) {
        if (!(element instanceof ExtendedGherkinElement)) {
            return null;
        }
        IElementType type = element.getNode().getElementType();
        for (NodeKind kind : NodeKind.values()) {
            if (type.equals(ExtendedGherkinTokenTypes.nodeType(kind))) {
                return kind;
            }
        }
        return null;
    }

    /**
     * @param file   a feature file
     * @param kind   a syntax node's kind
     * @param offset where the node starts
     * @return the PSI element of the node of {@code kind} starting at {@code offset}, or {@code null}
     */
    public static @Nullable PsiElement element(@NotNull PsiFile file, @NotNull NodeKind kind, int offset) {
        for (PsiElement current = file.findElementAt(offset); current != null && !(current instanceof PsiFile);
             current = current.getParent()) {
            if (current.getTextRange().getStartOffset() != offset) {
                return null;
            }
            if (kind(current) == kind) {
                return current;
            }
        }
        return null;
    }
}
