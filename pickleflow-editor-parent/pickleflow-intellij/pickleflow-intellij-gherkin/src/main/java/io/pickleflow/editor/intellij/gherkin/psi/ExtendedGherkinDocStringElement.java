package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.ElementManipulators;
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiLanguageInjectionHost;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * PSI element for {@code DOC_STRING} nodes, acting as a {@link PsiLanguageInjectionHost} for embedded languages.
 */
public final class ExtendedGherkinDocStringElement extends ExtendedGherkinElement implements PsiLanguageInjectionHost {

    public ExtendedGherkinDocStringElement(@NotNull ASTNode node) {
        super(node);
    }

    /**
     * Returns the trimmed DocString content type token text (e.g. {@code json} or {@code xml}), or empty if absent.
     */
    public @NotNull String contentType() {
        ASTNode contentTypeNode = getNode().findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.DOCSTRING_CONTENT_TYPE));
        if (contentTypeNode != null) {
            return contentTypeNode.getText().strip();
        }
        String text = getText();
        int firstLineEnd = lineEnd(text, 0);
        if (firstLineEnd < 3) {
            return "";
        }
        return text.substring(3, firstLineEnd).strip();
    }

    /**
     * Returns the body {@link TextRange} between the opening fence newline and the closing fence line start, or
     * {@code null} when the DocString is unclosed or empty.
     */
    public @Nullable TextRange contentTextRange() {
        String text = getText();
        if (text.length() < 3) {
            return null;
        }
        String fence = text.startsWith("\"\"\"") ? "\"\"\"" : (text.startsWith("```") ? "```" : null);
        if (fence == null) {
            return null;
        }
        int firstLineEnd = lineEnd(text, 0);
        if (firstLineEnd >= text.length()) {
            return null;
        }
        int bodyStart = skipLineBreak(text, firstLineEnd);
        int lastBreak = Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r'));
        if (lastBreak < firstLineEnd) {
            return null;
        }
        int closingLineStart = lastBreak + 1;
        if (!text.substring(closingLineStart).strip().equals(fence)) {
            return null;
        }
        if (closingLineStart <= bodyStart) {
            return null;
        }
        return TextRange.create(bodyStart, closingLineStart);
    }

    @Override
    public boolean isValidHost() {
        return !contentType().isEmpty() && contentTextRange() != null;
    }

    @Override
    public PsiLanguageInjectionHost updateText(@NotNull String text) {
        return ElementManipulators.handleContentChange(this, text);
    }

    @Override
    public @NotNull LiteralTextEscaper<? extends PsiLanguageInjectionHost> createLiteralTextEscaper() {
        return LiteralTextEscaper.createSimple(this);
    }

    private static int lineEnd(String text, int from) {
        int at = from;
        while (at < text.length() && text.charAt(at) != '\n' && text.charAt(at) != '\r') {
            at++;
        }
        return at;
    }

    private static int skipLineBreak(String text, int lineEnd) {
        if (lineEnd >= text.length()) {
            return text.length();
        }
        if (text.charAt(lineEnd) == '\r' && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }
}
