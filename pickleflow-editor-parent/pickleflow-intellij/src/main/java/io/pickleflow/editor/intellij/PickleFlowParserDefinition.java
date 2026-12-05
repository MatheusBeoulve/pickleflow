package io.pickleflow.editor.intellij;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import org.jetbrains.annotations.NotNull;

/**
 * Lightweight parser definition creating {@link PickleFlowDocStringElement} hosts for DocStrings while delegating
 * diagnostics, highlighting, completions, and navigation to LSP4IJ.
 */
public final class PickleFlowParserDefinition implements ParserDefinition {

    @Override
    public @NotNull Lexer createLexer(Project project) {
        return new PickleFlowDocStringLexer();
    }

    @Override
    public @NotNull PsiParser createParser(Project project) {
        return (IElementType root, PsiBuilder builder) -> {
            PsiBuilder.Marker rootMarker = builder.mark();
            while (!builder.eof()) {
                if (builder.getTokenType() == PickleFlowTokenTypes.DOC_STRING) {
                    PsiBuilder.Marker docMarker = builder.mark();
                    builder.advanceLexer();
                    docMarker.done(PickleFlowTokenTypes.DOC_STRING_NODE);
                } else {
                    builder.advanceLexer();
                }
            }
            rootMarker.done(root);
            return builder.getTreeBuilt();
        };
    }

    @Override
    public @NotNull IFileElementType getFileNodeType() {
        return PickleFlowTokenTypes.FILE;
    }

    @Override
    public @NotNull TokenSet getCommentTokens() {
        return TokenSet.EMPTY;
    }

    @Override
    public @NotNull TokenSet getStringLiteralElements() {
        return TokenSet.EMPTY;
    }

    @Override
    public @NotNull PsiElement createElement(ASTNode node) {
        if (node.getElementType() == PickleFlowTokenTypes.DOC_STRING_NODE) {
            return new PickleFlowDocStringElement(node);
        }
        return new ASTWrapperPsiElement(node);
    }

    @Override
    public @NotNull PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new PickleFlowFeatureFile(viewProvider);
    }
}
