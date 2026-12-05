package io.pickleflow.editor.intellij;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Line-scanning lexer that isolates {@code """..."""} and {@code ```...```} DocString blocks as atomic
 * {@link PickleFlowTokenTypes#DOC_STRING} tokens while coalescing everything else into
 * {@link PickleFlowTokenTypes#PLAIN_TEXT}.
 */
public final class PickleFlowDocStringLexer extends LexerBase {

    private CharSequence buffer = "";
    private int startOffset;
    private int endOffset;
    private int tokenStart;
    private int tokenEnd;
    private @Nullable IElementType tokenType;

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.startOffset = startOffset;
        this.endOffset = endOffset;
        this.tokenStart = startOffset;
        this.tokenEnd = startOffset;
        advance();
    }

    @Override
    public int getState() {
        return 0;
    }

    @Override
    public @Nullable IElementType getTokenType() {
        return tokenType;
    }

    @Override
    public int getTokenStart() {
        return tokenStart;
    }

    @Override
    public int getTokenEnd() {
        return tokenEnd;
    }

    @Override
    public void advance() {
        tokenStart = tokenEnd;
        if (tokenStart >= endOffset) {
            tokenType = null;
            return;
        }
        String openingFence = openingFenceAtLine(tokenStart);
        if (openingFence != null) {
            tokenType = PickleFlowTokenTypes.DOC_STRING;
            tokenEnd = scanClosingFence(tokenStart, openingFence);
            return;
        }
        tokenType = PickleFlowTokenTypes.PLAIN_TEXT;
        int cursor = nextLineStart(lineEnd(tokenStart));
        while (cursor < endOffset && openingFenceAtLine(cursor) == null) {
            cursor = nextLineStart(lineEnd(cursor));
        }
        tokenEnd = Math.min(cursor, endOffset);
    }

    @Override
    public @NotNull CharSequence getBufferSequence() {
        return buffer;
    }

    @Override
    public int getBufferEnd() {
        return endOffset;
    }

    private int scanClosingFence(int openLineStart, String fence) {
        int cursor = nextLineStart(lineEnd(openLineStart));
        while (cursor < endOffset) {
            int rawEnd = lineEnd(cursor);
            int first = skipSpaces(cursor, rawEnd);
            int last = trimRightSpaces(first, rawEnd);
            if (last - first == 3 && matches(first, fence)) {
                return rawEnd;
            }
            cursor = nextLineStart(rawEnd);
        }
        return endOffset;
    }

    private @Nullable String openingFenceAtLine(int lineStart) {
        int rawEnd = lineEnd(lineStart);
        int first = skipSpaces(lineStart, rawEnd);
        if (rawEnd - first < 3) {
            return null;
        }
        if (matches(first, "\"\"\"")) {
            return "\"\"\"";
        }
        if (matches(first, "```")) {
            return "```";
        }
        return null;
    }

    private boolean matches(int offset, String fence) {
        return buffer.charAt(offset) == fence.charAt(0)
                && buffer.charAt(offset + 1) == fence.charAt(1)
                && buffer.charAt(offset + 2) == fence.charAt(2);
    }

    private int skipSpaces(int from, int limit) {
        int at = from;
        while (at < limit && isHorizontalSpace(buffer.charAt(at))) {
            at++;
        }
        return at;
    }

    private int trimRightSpaces(int from, int to) {
        int at = to;
        while (at > from && isHorizontalSpace(buffer.charAt(at - 1))) {
            at--;
        }
        return at;
    }

    private int lineEnd(int from) {
        int at = from;
        while (at < endOffset && buffer.charAt(at) != '\n' && buffer.charAt(at) != '\r') {
            at++;
        }
        return at;
    }

    private int nextLineStart(int lineEnd) {
        if (lineEnd >= endOffset) {
            return endOffset;
        }
        if (buffer.charAt(lineEnd) == '\r' && lineEnd + 1 < endOffset && buffer.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t';
    }
}
