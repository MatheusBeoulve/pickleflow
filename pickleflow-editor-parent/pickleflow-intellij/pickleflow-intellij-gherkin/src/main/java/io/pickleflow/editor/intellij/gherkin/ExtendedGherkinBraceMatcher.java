package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.BracePair;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Matches paired braces inside Extended Gherkin annotation tags, lists, and objects.
 */
public final class ExtendedGherkinBraceMatcher implements PairedBraceMatcher {

    private static final BracePair[] PAIRS = {
            new BracePair(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.LPAREN),
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.RPAREN),
                    true),
            new BracePair(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.LBRACKET),
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.RBRACKET),
                    false),
            new BracePair(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.LBRACE),
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.RBRACE),
                    false)
    };

    @Override
    public BracePair @NotNull [] getPairs() {
        return PAIRS;
    }

    @Override
    public boolean isPairedBracesAllowedBeforeType(@NotNull IElementType lbraceType,
                                                   @Nullable IElementType contextType) {
        return true;
    }

    @Override
    public int getCodeConstructStart(@NotNull PsiFile file, int openingBraceOffset) {
        return openingBraceOffset;
    }
}
