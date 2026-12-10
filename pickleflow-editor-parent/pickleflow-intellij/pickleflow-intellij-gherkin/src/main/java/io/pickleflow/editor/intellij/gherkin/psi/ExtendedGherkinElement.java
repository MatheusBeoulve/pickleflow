package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.navigation.ItemPresentation;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Base PSI element for composite Extended Gherkin syntax nodes. A feature, rule, background, scenario or Examples is
 * at its header: it navigates to its keyword, past the tags above it, and is presented by its header line.
 */
@SuppressWarnings("serial") // IntelliJ ASTWrapperPsiElement is Serializable without serialVersionUID
public class ExtendedGherkinElement extends ASTWrapperPsiElement {

    public ExtendedGherkinElement(@NotNull ASTNode node) {
        super(node);
    }

    @Override
    public int getTextOffset() {
        ASTNode keyword = headerKeyword();
        return keyword != null ? keyword.getStartOffset() : super.getTextOffset();
    }

    @Override
    public @Nullable ItemPresentation getPresentation() {
        return headerKeyword() != null ? new ExtendedGherkinPresentation(this) : super.getPresentation();
    }

    /** @return the keyword of its header, such as {@code Scenario}, or {@code null} for a node with none */
    @Nullable ASTNode headerKeyword() {
        for (ASTNode child = getNode().getFirstChildNode(); child != null; child = child.getTreeNext()) {
            for (TokenKind kind : TokenKind.values()) {
                if (kind.isHeaderKeyword() && ExtendedGherkinTokenTypes.tokenType(kind).equals(child.getElementType())) {
                    return child;
                }
            }
        }
        return null;
    }
}
