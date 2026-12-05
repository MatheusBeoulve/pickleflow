package io.pickleflow.editor.intellij;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.ElementManipulators;
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiLanguageInjectionHost;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * PSI host element wrapping a Gherkin DocString ({@code """..."""} or {@code ```...```}) so IntelliJ can inject
 * embedded languages into its body range.
 */
public final class PickleFlowDocStringElement extends ASTWrapperPsiElement implements PsiLanguageInjectionHost {

    public PickleFlowDocStringElement(@NotNull ASTNode node) {
        super(node);
    }

    /**
     * Returns the trimmed content type written on the opening fence line (e.g. {@code json} or {@code xml}), or
     * an empty string when omitted or invalid.
     */
    public @NotNull String contentType() {
        String text = getText();
        int firstLineEnd = lineEnd(text, 0);
        int pos = skipHorizontalSpace(text, 0, firstLineEnd);
        if (firstLineEnd - pos < 3) {
            return "";
        }
        String fence = fenceAt(text, pos);
        if (fence == null) {
            return "";
        }
        return text.substring(pos + 3, firstLineEnd).strip();
    }

    /**
     * Returns the body {@link TextRange} inside this element (between the opening fence line break and the closing
     * fence line start), or {@code null} when the DocString is unclosed or empty.
     */
    public @Nullable TextRange contentTextRange() {
        String text = getText();
        int firstLineEnd = lineEnd(text, 0);
        int openAt = skipHorizontalSpace(text, 0, firstLineEnd);
        String fence = firstLineEnd - openAt >= 3 ? fenceAt(text, openAt) : null;
        if (fence == null || firstLineEnd >= text.length()) {
            return null;
        }
        int bodyStart = skipLineBreak(text, firstLineEnd);
        int lastBreak = Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r'));
        if (lastBreak < firstLineEnd) {
            return null;
        }
        int closingLineStart = lastBreak + 1;
        int closeFirst = skipHorizontalSpace(text, closingLineStart, text.length());
        int closeLast = trimRightHorizontalSpace(text, closeFirst, text.length());
        if (closeLast - closeFirst != 3 || !text.regionMatches(closeFirst, fence, 0, 3)) {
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

    private static @Nullable String fenceAt(String text, int offset) {
        if (text.startsWith("\"\"\"", offset)) {
            return "\"\"\"";
        }
        if (text.startsWith("```", offset)) {
            return "```";
        }
        return null;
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

    private static int skipHorizontalSpace(String text, int from, int limit) {
        int at = from;
        while (at < limit && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return at;
    }

    private static int trimRightHorizontalSpace(String text, int from, int to) {
        int at = to;
        while (at > from && (text.charAt(at - 1) == ' ' || text.charAt(at - 1) == '\t')) {
            at--;
        }
        return at;
    }
}
