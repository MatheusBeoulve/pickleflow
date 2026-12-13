package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.ElementManipulators;
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLanguageInjectionHost;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.syntax.DocStringInjection;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * PSI element for {@code DOC_STRING} nodes, acting as a {@link PsiLanguageInjectionHost} backed by
 * {@link DocStringInjection}.
 */
@SuppressWarnings("serial") // ExtendedGherkinElement is Serializable without serialVersionUID
public final class ExtendedGherkinDocStringElement extends ExtendedGherkinElement implements PsiLanguageInjectionHost {

    public ExtendedGherkinDocStringElement(@NotNull ASTNode node) {
        super(node);
    }

    /**
     * Resolves the shared {@link DocStringInjection} for this DocString node from the cached syntax tree.
     */
    public @Nullable DocStringInjection docStringInjection() {
        PsiFile file = getContainingFile();
        if (file == null) {
            return null;
        }
        int hostStart = getTextRange().getStartOffset();
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);
        List<SyntaxNode> path = tree.nodesAt(hostStart);
        for (int i = path.size() - 1; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.DOC_STRING && node.offset() == hostStart) {
                return DocStringInjection.of(tree, node, DocStringLanguages.none());
            }
        }
        return null;
    }

    /**
     * Returns the trimmed DocString content type token text (e.g. {@code json} or {@code xml}), or empty if absent.
     */
    public @NotNull String contentType() {
        DocStringInjection injection = docStringInjection();
        if (injection != null && injection.contentType() != null) {
            return injection.contentType().strip();
        }
        ASTNode contentTypeNode = getNode().findChildByType(
                ExtendedGherkinTokenTypes.tokenType(TokenKind.DOCSTRING_CONTENT_TYPE));
        return contentTypeNode != null ? contentTypeNode.getText().strip() : "";
    }

    /**
     * Returns the body {@link TextRange} derived from {@link DocStringInjection}, or {@code null} when the DocString
     * has no content.
     */
    public @Nullable TextRange contentTextRange() {
        DocStringInjection injection = docStringInjection();
        if (injection == null || injection.content().isEmpty()) {
            return null;
        }
        int hostStart = getTextRange().getStartOffset();
        int len = getTextLength();
        int startRel = Math.max(0, Math.min(len, injection.documentOffset(0) - hostStart));
        int endRel = Math.max(startRel, Math.min(len, injection.documentOffset(injection.content().length()) - hostStart));
        return endRel > startRel ? TextRange.create(startRel, endRel) : null;
    }

    @Override
    public boolean isValidHost() {
        DocStringInjection injection = docStringInjection();
        return injection != null && !injection.ranges().isEmpty() && !contentType().isEmpty();
    }

    @Override
    public PsiLanguageInjectionHost updateText(@NotNull String text) {
        return ElementManipulators.handleContentChange(this, text);
    }

    @Override
    public @NotNull LiteralTextEscaper<? extends PsiLanguageInjectionHost> createLiteralTextEscaper() {
        return LiteralTextEscaper.createSimple(this);
    }
}
