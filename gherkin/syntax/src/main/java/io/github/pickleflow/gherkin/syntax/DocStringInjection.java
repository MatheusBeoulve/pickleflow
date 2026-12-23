package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The content of a DocString, as the language of its content type reads it, and where each of its characters is in
 * the document: editors inject the language into {@link #ranges()}, and map the language's positions back with
 * {@link #documentOffset(int)}.
 *
 * <p>The content is the lines between the fences, each without the opening fence's indentation (or as much of it as
 * the line has), and with escaped fences ({@code \"\"\"}) read as fences. A DocString never closed runs to the end of
 * the text.</p>
 *
 * @since 0.1.0
 */
public final class DocStringInjection {

    /**
     * A run of content that is also a run of the document, on one line.
     *
     * @param offset        where it starts in the document
     * @param end           where it ends in the document
     * @param contentOffset where it starts in the content
     */
    public record Range(int offset, int end, int contentOffset) {}

    private final SyntaxNode node;
    private final String fence;
    private final @Nullable String contentType;
    private final @Nullable DocStringLanguage language;
    private final String content;
    private final int[] offsets;
    private final int line;

    private DocStringInjection(SyntaxNode node, String fence, @Nullable String contentType,
                               @Nullable DocStringLanguage language, String content, int[] offsets, int line) {
        this.node = node;
        this.fence = fence;
        this.contentType = contentType;
        this.language = language;
        this.content = content;
        this.offsets = offsets;
        this.line = line;
    }

    /**
     * @param tree      a syntax tree
     * @param docString one of its {@link NodeKind#DOC_STRING} nodes
     * @param languages the languages DocStrings may be written in
     * @return the DocString's content, and the language reading its content type, if any
     * @throws IllegalArgumentException if the node is not a DocString
     */
    public static DocStringInjection of(SyntaxTree tree, SyntaxNode docString, DocStringLanguages languages) {
        Objects.requireNonNull(languages, "languages");
        List<SyntaxToken> fences = new ArrayList<>();
        for (SyntaxElement child : docString.children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DOCSTRING_FENCE) {
                fences.add(token);
            }
        }
        if (docString.kind() != NodeKind.DOC_STRING || fences.isEmpty()) {
            throw new IllegalArgumentException(docString + " is not a DocString");
        }
        SyntaxToken open = fences.get(0);
        int openingLine = tree.line(open.offset());
        String fence = open.text();
        String escapedFence = "\\" + fence.charAt(0) + "\\" + fence.charAt(1) + "\\" + fence.charAt(2);
        int margin = tree.column(open.offset()) - 1;
        int first = tree.line(open.offset()) + 1;
        int last = fences.size() > 1 ? tree.line(fences.get(1).offset()) - 1 : tree.line(docString.end());
        StringBuilder content = new StringBuilder();
        int[] offsets = new int[16];
        int size = 0;
        int end = open.end();
        for (int line = first; line <= last; line++) {
            String raw = tree.lineText(line);
            int start = tree.lineStart(line);
            if (line > first) {
                content.append('\n');
                offsets = grow(offsets, size);
                offsets[size++] = end;
            }
            int at = Math.min(margin, indentation(raw));
            while (at < raw.length()) {
                offsets = grow(offsets, size + 3);
                if (raw.startsWith(escapedFence, at)) {
                    for (int quote = 0; quote < 3; quote++) {
                        content.append(fence.charAt(quote));
                        offsets[size++] = start + at + 1 + 2 * quote;
                    }
                    at += escapedFence.length();
                } else {
                    content.append(raw.charAt(at));
                    offsets[size++] = start + at;
                    at++;
                }
            }
            end = start + raw.length();
        }
        offsets = grow(offsets, size);
        offsets[size++] = end;
        SyntaxToken type = docString.token(TokenKind.DOCSTRING_CONTENT_TYPE);
        String contentType = type != null ? type.text() : null;
        DocStringLanguage language = contentType != null ? languages.find(contentType).orElse(null) : null;
        return new DocStringInjection(docString, fence, contentType, language, content.toString(),
                Arrays.copyOf(offsets, size), openingLine);
    }

    /**
     * @return the {@link NodeKind#DOC_STRING} node
     */
    public SyntaxNode node() {
        return node;
    }

    /** @return the 1-based line of the opening delimiter */
    public int line() {
        return line;
    }

    /**
     * @return the fence it opens with: {@code """} or {@code ```}
     */
    public String fence() {
        return fence;
    }

    /**
     * @return the content type after the opening fence, such as {@code json}, or {@code null} if it has none
     */
    public @Nullable String contentType() {
        return contentType;
    }

    /**
     * @return the language that reads the content type, or {@code null} if none does: the content is plain text
     */
    public @Nullable DocStringLanguage language() {
        return language;
    }

    /**
     * @return the content, lines joined by {@code \n}
     */
    public String content() {
        return content;
    }

    /**
     * @param contentOffset an offset in the content, or its length
     * @return the offset of that character in the document; for the content's length, the end of its last line
     */
    public int documentOffset(int contentOffset) {
        Objects.checkIndex(contentOffset, offsets.length);
        return offsets[contentOffset];
    }

    /**
     * @return the content's runs in the document, in order, a line split where an escaped fence was read; empty lines
     *         have none
     */
    public List<Range> ranges() {
        List<Range> ranges = new ArrayList<>();
        int start = 0;
        while (start < content.length()) {
            if (content.charAt(start) == '\n') {
                start++;
                continue;
            }
            int last = start;
            while (last + 1 < content.length() && content.charAt(last + 1) != '\n'
                    && offsets[last + 1] == offsets[last] + 1) {
                last++;
            }
            ranges.add(new Range(offsets[start], offsets[last] + 1, start));
            start = last + 1;
        }
        return ranges;
    }

    private static int[] grow(int[] offsets, int needed) {
        return needed < offsets.length ? offsets : Arrays.copyOf(offsets, Math.max(needed + 1, offsets.length * 2));
    }

    private static int indentation(String text) {
        int at = 0;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }
}
