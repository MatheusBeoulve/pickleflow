package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

/**
 * Wires {@link ExtendedGherkinLexerAdapter}, {@link ExtendedGherkinParser}, and the Extended Gherkin PSI elements.
 */
public final class ExtendedGherkinParserDefinition implements ParserDefinition {

    private static final TokenSet COMMENTS = TokenSet.create(ExtendedGherkinTokenTypes.tokenType(TokenKind.COMMENT));

    @Override
    public @NotNull Lexer createLexer(Project project) {
        return new ExtendedGherkinLexerAdapter(ExtendedGherkinDialects.of(project));
    }

    @Override
    public @NotNull PsiParser createParser(Project project) {
        return new ExtendedGherkinParser();
    }

    @Override
    public @NotNull IFileElementType getFileNodeType() {
        return ExtendedGherkinTokenTypes.FILE;
    }

    @Override
    public @NotNull TokenSet getWhitespaceTokens() {
        // Keep whitespace tokens visible to PsiBuilder so builder offsets match SyntaxTree offsets 1-to-1.
        return TokenSet.EMPTY;
    }

    /** {@code # ...} lines, which the TODO view, spelling and comment actions know as comments; not directives. */
    @Override
    public @NotNull TokenSet getCommentTokens() {
        return COMMENTS;
    }

    @Override
    public @NotNull TokenSet getStringLiteralElements() {
        return TokenSet.EMPTY;
    }

    @Override
    public @NotNull PsiElement createElement(ASTNode node) {
        IElementType type = node.getElementType();
        if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.DOC_STRING))) {
            return new ExtendedGherkinDocStringElement(node);
        }
        if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.STEP))) {
            return new ExtendedGherkinStepElement(node);
        }
        if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.TAG))) {
            return new ExtendedGherkinTagElement(node);
        }
        return new ExtendedGherkinElement(node);
    }

    @Override
    public @NotNull PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new ExtendedGherkinFile(viewProvider);
    }
}
