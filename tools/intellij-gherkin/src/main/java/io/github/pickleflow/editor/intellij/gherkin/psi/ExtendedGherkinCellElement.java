package io.github.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.psi.PsiElement;
import com.intellij.psi.tree.IElementType;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jspecify.annotations.Nullable;

/**
 * A table cell that is no column's declaration (see {@link ExtendedGherkinColumnElement}): a step table's, or a value
 * of an Examples table, which may refer to what reads it.
 */
@SuppressWarnings("serial") // LeafPsiElement is Serializable without serialVersionUID
public final class ExtendedGherkinCellElement extends ExtendedGherkinReferenceLeaf {

    public ExtendedGherkinCellElement(IElementType type, CharSequence text) {
        super(type, text);
    }

    /** @return the header cell declaring the column of this value of an Examples table, else {@code null} */
    public @Nullable ExtendedGherkinColumnElement columnHeader() {
        PsiElement row = getParent();
        if (!isExamplesRow(row)) {
            return null;
        }
        PsiElement header = firstRow(row.getParent());
        return header == null ? null : columnAt(header, column());
    }

    /** @return how many cells come before it in its row, counted by the pipes before it */
    private int column() {
        int pipes = 0;
        for (PsiElement sibling = getPrevSibling(); sibling != null; sibling = sibling.getPrevSibling()) {
            if (is(sibling, TokenKind.PIPE)) {
                pipes++;
            }
        }
        return pipes - 1;
    }

    private static @Nullable ExtendedGherkinColumnElement columnAt(PsiElement row, int column) {
        int pipes = 0;
        for (PsiElement child = row.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (is(child, TokenKind.PIPE)) {
                if (pipes++ > column) {
                    return null;
                }
            } else if (child instanceof ExtendedGherkinColumnElement cell && pipes - 1 == column) {
                return cell;
            }
        }
        return null;
    }

    private static boolean isExamplesRow(@Nullable PsiElement row) {
        if (row == null || ExtendedGherkinPsi.kind(row) != NodeKind.ROW) {
            return false;
        }
        PsiElement table = row.getParent();
        return table != null
                && ExtendedGherkinPsi.kind(table) == NodeKind.DATA_TABLE
                && ExtendedGherkinPsi.kind(table.getParent()) == NodeKind.EXAMPLES;
    }

    private static @Nullable PsiElement firstRow(@Nullable PsiElement table) {
        for (PsiElement child = table != null ? table.getFirstChild() : null; child != null;
             child = child.getNextSibling()) {
            if (ExtendedGherkinPsi.kind(child) == NodeKind.ROW) {
                return child;
            }
        }
        return null;
    }

    private static boolean is(PsiElement element, TokenKind kind) {
        return element.getNode().getElementType().equals(ExtendedGherkinTokenTypes.tokenType(kind));
    }
}
