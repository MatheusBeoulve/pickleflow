package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter.Options;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One run of {@link GherkinFormatter} over a tree: it writes every node at its depth's margin into one buffer, keeping
 * comments, blank lines and the text of what does not parse.
 */
final class FormatSession {

    final SyntaxTree tree;
    private final DocStringLanguages docStringLanguages;
    final Options options;
    final String eol;
    final StringBuilder out;
    private final List<String> margins = new ArrayList<>();

    FormatSession(SyntaxTree tree, DocStringLanguages docStringLanguages, Options options) {
        this.tree = tree;
        this.docStringLanguages = docStringLanguages;
        this.options = options;
        this.eol = options.lineSeparator();
        this.out = new StringBuilder(tree.text().length());
    }

    String format() {
        formatContainerBody(tree.root(), 0, 0, true);
        if (out.isEmpty()) {
            return "";
        }
        if (tree.text().startsWith("\uFEFF")) {
            return "\uFEFF" + out;
        }
        return out.toString();
    }

    private void formatContainerBody(SyntaxNode container, int startIndex, int childDepth, boolean fileLevel) {
        SyntaxElement[] children = container.rawChildren();
        List<SyntaxToken> gap = new ArrayList<>();
        // a line break the gap starts after: a header's, kept by the header, or none
        int leading = startIndex > 0 && children[startIndex - 1] instanceof SyntaxToken previous
                && previous.kind() == TokenKind.NEWLINE ? 1 : 0;
        boolean emitted = !fileLevel;
        int commentDepth = fileLevel ? 0 : childDepth;
        for (int i = startIndex; i < children.length; i++) {
            SyntaxElement child = children[i];
            switch (child) {
                case SyntaxToken token -> {
                    if (token.kind() != TokenKind.WHITESPACE) {
                        gap.add(token);
                    }
                }
                case SyntaxNode node -> {
                    boolean separated = isSeparated(node, fileLevel, gap, leading, emitted);
                    flushGapBeforeNode(gap, leading, separated, commentDepth, childDepth);
                    gap.clear();
                    formatNode(node, childDepth);
                    emitted = true;
                    leading = 0;
                }
            }
        }
        if (!gap.isEmpty()) {
            flushTrailingGap(gap, leading, emitted, commentDepth);
        }
    }

    private static boolean isSeparated(SyntaxNode node, boolean fileLevel, List<SyntaxToken> gap, int leading,
                                       boolean emitted) {
        if (!emitted) {
            return false;
        }
        if (fileLevel) {
            if (node.kind() == NodeKind.FEATURE) {
                return true;
            }
            if (node.kind() == NodeKind.ERROR || node.kind() == NodeKind.TAGS) {
                return hasBlankLine(gap, leading) >= 0;
            }
            return false;
        }
        return switch (node.kind()) {
            case BACKGROUND, SCENARIO, RULE, EXAMPLES -> true;
            case TAGS, ERROR -> hasBlankLine(gap, leading) >= 0;
            default -> false;
        };
    }

    private void flushGapBeforeNode(List<SyntaxToken> gap, int leading, boolean separated, int beforeBlankDepth,
                                    int afterBlankDepth) {
        if (gap.isEmpty()) {
            if (separated) {
                out.append(eol);
            }
            return;
        }
        if (!separated) {
            for (SyntaxToken token : gap) {
                if (isCommentOrDirective(token)) {
                    appendComment(token, afterBlankDepth);
                }
            }
            return;
        }
        int split = lastBlankLineEnd(gap, leading);
        if (split < 0) {
            out.append(eol);
            for (SyntaxToken token : gap) {
                if (isCommentOrDirective(token)) {
                    appendComment(token, afterBlankDepth);
                }
            }
            return;
        }
        for (int i = 0; i < split; i++) {
            SyntaxToken token = gap.get(i);
            if (isCommentOrDirective(token)) {
                appendComment(token, beforeBlankDepth);
            }
        }
        out.append(eol);
        for (int i = split; i < gap.size(); i++) {
            SyntaxToken token = gap.get(i);
            if (isCommentOrDirective(token)) {
                appendComment(token, afterBlankDepth);
            }
        }
    }

    private void flushTrailingGap(List<SyntaxToken> gap, int leading, boolean emitted, int commentDepth) {
        boolean needBlank = emitted && hasBlankLineBeforeComment(gap, leading);
        boolean firstComment = true;
        for (SyntaxToken token : gap) {
            if (isCommentOrDirective(token)) {
                if (firstComment && needBlank) {
                    out.append(eol);
                }
                firstComment = false;
                appendComment(token, commentDepth);
            }
        }
    }

    /**
     * Where the first blank line of {@code gap} ends, or {@code -1}; {@code leading} counts the line break it starts
     * after, if any.
     */
    private static int hasBlankLine(List<SyntaxToken> gap, int leading) {
        int newlines = leading;
        for (int i = 0; i < gap.size(); i++) {
            TokenKind kind = gap.get(i).kind();
            if (kind == TokenKind.NEWLINE) {
                newlines++;
                if (newlines >= 2) {
                    return i + 1;
                }
            } else if (kind != TokenKind.WHITESPACE) {
                newlines = 0;
            }
        }
        return -1;
    }

    private static int lastBlankLineEnd(List<SyntaxToken> gap, int leading) {
        int newlines = leading;
        int split = -1;
        for (int i = 0; i < gap.size(); i++) {
            TokenKind kind = gap.get(i).kind();
            if (kind == TokenKind.NEWLINE) {
                newlines++;
                if (newlines >= 2) {
                    split = i + 1;
                }
            } else if (kind != TokenKind.WHITESPACE) {
                newlines = 0;
            }
        }
        return split;
    }

    private static boolean hasBlankLineBeforeComment(List<SyntaxToken> gap, int leading) {
        int newlines = leading;
        for (SyntaxToken token : gap) {
            if (token.kind() == TokenKind.NEWLINE) {
                newlines++;
            } else if (isCommentOrDirective(token)) {
                return newlines >= 2;
            }
        }
        return false;
    }

    void formatNode(SyntaxNode node, int depth) {
        switch (node.kind()) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> formatElement(node, depth);
            case DESCRIPTION -> formatDescription(node, depth);
            case STEP -> formatStep(node, depth);
            case DATA_TABLE -> formatDataTable(node, depth);
            case DOC_STRING -> formatDocString(node, depth);
            case TAGS -> new TagFormatting(this).formatTags(node, depth);
            case ERROR -> formatError(node, depth);
            default -> formatRawTokens(node, depth);
        }
    }

    private void formatElement(SyntaxNode node, int depth) {
        SyntaxElement[] children = node.rawChildren();
        SyntaxToken keyword = null;
        SyntaxToken colon = null;
        SyntaxToken name = null;
        int lastTagsEnd = -1;
        int index = 0;
        while (index < children.length) {
            SyntaxElement child = children[index];
            if (child instanceof SyntaxNode inner) {
                if (inner.kind() == NodeKind.TAGS) {
                    new TagFormatting(this).formatTags(inner, depth);
                    lastTagsEnd = inner.end() > inner.offset() ? inner.end() : -1;
                    index++;
                    continue;
                }
                break;
            }
            SyntaxToken token = (SyntaxToken) child;
            if (token.kind().isHeaderKeyword()) {
                keyword = token;
            } else if (token.kind() == TokenKind.COLON) {
                colon = token;
            } else if (token.kind() == TokenKind.NAME) {
                name = token;
            } else if (isCommentOrDirective(token) && keyword == null) {
                if (token.kind() == TokenKind.COMMENT && lastTagsEnd > 0
                        && tree.line(token.offset()) == tree.line(lastTagsEnd - 1) && endsWithEol()) {
                    out.setLength(out.length() - eol.length());
                    out.append(' ');
                    token.appendTo(out);
                    out.append(eol);
                } else {
                    appendComment(token, depth);
                }
                lastTagsEnd = -1;
            } else if (token.kind() == TokenKind.NEWLINE && keyword != null) {
                index++;
                break;
            }
            index++;
        }
        if (keyword != null) {
            out.append(margin(depth));
            keyword.appendTo(out);
            if (colon != null) {
                out.append(':');
            }
            if (name != null) {
                out.append(' ');
                name.appendTo(out);
            }
            out.append(eol);
        }
        formatContainerBody(node, index, depth + 1, false);
    }

    private void formatDescription(SyntaxNode node, int depth) {
        Map<Integer, String> textLines = new HashMap<>();
        Map<Integer, SyntaxToken> comments = new HashMap<>();
        int firstLine = Integer.MAX_VALUE;
        int lastLine = 0;
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxToken token) {
                if (token.kind() == TokenKind.TEXT) {
                    int line = tree.line(token.offset());
                    firstLine = Math.min(firstLine, line);
                    lastLine = Math.max(lastLine, line);
                    textLines.put(line, tree.lineText(line));
                } else if (isCommentOrDirective(token)) {
                    comments.put(tree.line(token.offset()), token);
                }
            }
        }
        if (firstLine > lastLine) {
            return;
        }
        int minIndent = Integer.MAX_VALUE;
        for (String raw : textLines.values()) {
            minIndent = Math.min(minIndent, leadingWhitespace(raw));
        }
        if (minIndent == Integer.MAX_VALUE) {
            minIndent = 0;
        }
        String m = margin(depth);
        for (int line = firstLine; line <= lastLine; line++) {
            String raw = textLines.get(line);
            if (raw != null) {
                int cut = Math.min(minIndent, raw.length());
                out.append(m).append(raw.substring(cut).stripTrailing()).append(eol);
            } else {
                SyntaxToken comment = comments.get(line);
                if (comment != null) {
                    appendComment(comment, depth);
                } else {
                    out.append(eol);
                }
            }
        }
    }

    private void formatStep(SyntaxNode node, int depth) {
        SyntaxElement[] children = node.rawChildren();
        SyntaxToken keyword = null;
        SyntaxToken stepText = null;
        boolean hadSpace = false;
        int index = 0;
        while (index < children.length) {
            SyntaxElement child = children[index];
            if (child instanceof SyntaxNode) {
                break;
            }
            SyntaxToken token = (SyntaxToken) child;
            if (token.kind().isStepKeyword()) {
                keyword = token;
            } else if (token.kind() == TokenKind.WHITESPACE && keyword != null && stepText == null) {
                hadSpace = true;
            } else if (token.kind() == TokenKind.STEP_TEXT) {
                stepText = token;
            } else if (isCommentOrDirective(token) && keyword == null) {
                appendComment(token, depth);
            } else if (token.kind() == TokenKind.NEWLINE && keyword != null) {
                index++;
                break;
            }
            index++;
        }
        if (keyword != null) {
            out.append(margin(depth));
            keyword.appendTo(out);
            if (stepText != null) {
                if (hadSpace) {
                    out.append(' ');
                }
                stepText.appendTo(out);
            }
            out.append(eol);
        }
        formatContainerBody(node, index, depth + 1, false);
    }

    private void formatDataTable(SyntaxNode table, int depth) {
        SyntaxElement[] children = table.rawChildren();
        List<@Nullable List<String>> parsedRows = new ArrayList<>(children.length);
        int maxColumns = 0;
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxNode row && row.kind() == NodeKind.ROW) {
                List<String> cells = closedRowCells(row);
                parsedRows.add(cells);
                if (cells != null) {
                    maxColumns = Math.max(maxColumns, cells.size());
                }
            } else {
                parsedRows.add(null);
            }
        }
        int[] widths = new int[maxColumns];
        for (List<String> row : parsedRows) {
            if (row != null) {
                for (int c = 0; c < row.size(); c++) {
                    String cell = row.get(c);
                    widths[c] = Math.max(widths[c], cell.codePointCount(0, cell.length()));
                }
            }
        }
        String m = margin(depth);
        for (int i = 0; i < children.length; i++) {
            SyntaxElement child = children[i];
            if (child instanceof SyntaxNode row && row.kind() == NodeKind.ROW) {
                List<String> cells = parsedRows.get(i);
                if (cells != null) {
                    GherkinFormatter.appendFormattedRow(out, m, cells, widths, false, eol);
                } else {
                    out.append(m).append(row.text().strip()).append(eol);
                }
            } else if (child instanceof SyntaxToken token && isCommentOrDirective(token)) {
                appendComment(token, depth);
            } else if (child instanceof SyntaxNode inner) {
                formatNode(inner, depth);
            }
        }
    }

    private @Nullable List<String> closedRowCells(SyntaxNode row) {
        List<SyntaxToken> pipes = new ArrayList<>();
        SyntaxToken lastSignificant = null;
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token) {
                if (token.kind() == TokenKind.PIPE) {
                    pipes.add(token);
                }
                if (!token.kind().isTrivia()) {
                    lastSignificant = token;
                }
            }
        }
        if (pipes.size() < 2 || lastSignificant == null || lastSignificant.kind() != TokenKind.PIPE) {
            return null;
        }
        String text = tree.text();
        List<String> cells = new ArrayList<>(pipes.size() - 1);
        for (int i = 0; i + 1 < pipes.size(); i++) {
            cells.add(text.substring(pipes.get(i).end(), pipes.get(i + 1).offset()).strip());
        }
        return cells;
    }

    private void formatDocString(SyntaxNode docString, int depth) {
        SyntaxToken open = null;
        SyntaxToken close = null;
        SyntaxToken contentType = null;
        for (SyntaxElement child : docString.rawChildren()) {
            if (child instanceof SyntaxToken token) {
                if (token.kind() == TokenKind.DOCSTRING_FENCE) {
                    if (open == null) {
                        open = token;
                    } else {
                        close = token;
                    }
                } else if (token.kind() == TokenKind.DOCSTRING_CONTENT_TYPE) {
                    contentType = token;
                }
            }
        }
        if (open == null) {
            formatRawTokens(docString, depth);
            return;
        }
        String m = margin(depth);
        String fence = open.text();
        if (close == null) {
            out.append(m).append(fence);
            if (contentType != null) {
                out.append(contentType.text());
            }
            out.append(eol);
            int firstLine = tree.line(open.offset()) + 1;
            int lastLine = tree.line(Math.max(open.offset(), docString.end() - 1));
            for (int line = firstLine; line <= lastLine; line++) {
                out.append(tree.lineText(line)).append(eol);
            }
            return;
        }
        DocStringInjection injection = DocStringInjection.of(tree, docString, docStringLanguages);
        out.append(m).append(fence);
        if (injection.contentType() != null) {
            out.append(injection.contentType());
        }
        out.append(eol);
        String content = injection.content();
        boolean indented = false;
        if (injection.language() != null) {
            try {
                Optional<String> formatted = injection.language().format(content, m.length());
                if (formatted.isPresent()) {
                    content = formatted.get();
                    indented = true;
                }
            } catch (RuntimeException ignored) {
                // print content as written
            }
        }
        if (!content.isEmpty()) {
            String escapedFence = "\\" + fence.charAt(0) + "\\" + fence.charAt(1) + "\\" + fence.charAt(2);
            int pos = 0;
            int len = content.length();
            while (true) {
                int lineEnd = nextLineBreak(content, pos);
                String row = content.substring(pos, lineEnd).replace(fence, escapedFence);
                if (row.isBlank()) {
                    out.append(eol);
                } else {
                    if (!indented) {
                        out.append(m);
                    }
                    out.append(row).append(eol);
                }
                if (lineEnd >= len) {
                    break;
                }
                pos = advanceLineBreak(content, lineEnd);
            }
        }
        out.append(m).append(fence).append(eol);
    }

    void reindentNodeLines(SyntaxNode node, int depth) {
        if (node.end() <= node.offset()) {
            return;
        }
        int firstLine = tree.line(node.offset());
        int lastLine = tree.line(node.end() - 1);
        int minIndent = Integer.MAX_VALUE;
        for (int line = firstLine; line <= lastLine; line++) {
            String raw = nodeLineText(node, line, lastLine);
            if (!raw.isBlank()) {
                minIndent = Math.min(minIndent, leadingWhitespace(raw));
            }
        }
        if (minIndent == Integer.MAX_VALUE) {
            minIndent = 0;
        }
        String m = margin(depth);
        for (int line = firstLine; line <= lastLine; line++) {
            String raw = nodeLineText(node, line, lastLine);
            if (raw.isBlank()) {
                out.append(eol);
            } else {
                int cut = Math.min(minIndent, raw.length());
                out.append(m).append(raw.substring(cut).stripTrailing()).append(eol);
            }
        }
    }

    private String nodeLineText(SyntaxNode node, int line, int lastLine) {
        String raw = tree.lineText(line);
        if (line < lastLine) {
            return raw;
        }
        int limit = node.end() - tree.lineStart(line);
        return limit >= 0 && limit < raw.length() ? raw.substring(0, limit) : raw;
    }

    private void formatError(SyntaxNode error, int depth) {
        boolean[] onLine = {false};
        appendRawErrorChildren(error, depth, onLine);
        if (onLine[0]) {
            out.append(eol);
        }
    }

    private void appendRawErrorChildren(SyntaxNode node, int depth, boolean[] onLine) {
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                if (isStructuredNode(inner.kind())) {
                    if (onLine[0]) {
                        out.append(eol);
                        onLine[0] = false;
                    }
                    formatNode(inner, depth);
                } else {
                    appendRawErrorChildren(inner, depth, onLine);
                }
            } else {
                SyntaxToken token = (SyntaxToken) child;
                appendRawToken(token, depth, onLine);
            }
        }
    }

    private void formatRawTokens(SyntaxNode node, int depth) {
        boolean[] onLine = {false};
        appendAllRawTokens(node, depth, onLine);
        if (onLine[0]) {
            out.append(eol);
        }
    }

    private void appendAllRawTokens(SyntaxNode node, int depth, boolean[] onLine) {
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token -> appendRawToken(token, depth, onLine);
                case SyntaxNode inner -> appendAllRawTokens(inner, depth, onLine);
            }
        }
    }

    private void appendRawToken(SyntaxToken token, int depth, boolean[] onLine) {
        TokenKind kind = token.kind();
        if (kind == TokenKind.NEWLINE) {
            if (onLine[0]) {
                out.append(eol);
                onLine[0] = false;
            }
            return;
        }
        if (kind == TokenKind.WHITESPACE) {
            if (onLine[0]) {
                token.appendTo(out);
            }
            return;
        }
        if (!onLine[0]) {
            out.append(margin(depth));
            onLine[0] = true;
        }
        appendTokenWithNormalizedBreaks(token);
    }

    private void appendTokenWithNormalizedBreaks(SyntaxToken token) {
        if (!token.contains('\n') && !token.contains('\r')) {
            token.appendTo(out);
            return;
        }
        String raw = token.text();
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (c == '\r') {
                if (i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                out.append(eol);
            } else if (c == '\n') {
                out.append(eol);
            } else {
                out.append(c);
            }
        }
    }

    private static boolean isStructuredNode(NodeKind kind) {
        return switch (kind) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES, DESCRIPTION, STEP, DATA_TABLE, DOC_STRING, TAGS,
                    ERROR -> true;
            default -> false;
        };
    }

    void appendComment(SyntaxToken token, int depth) {
        out.append(margin(depth));
        token.appendTo(out);
        out.append(eol);
    }

    private boolean endsWithEol() {
        int len = eol.length();
        if (out.length() < len) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (out.charAt(out.length() - len + i) != eol.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    static boolean isCommentOrDirective(SyntaxToken token) {
        return token.kind() == TokenKind.COMMENT || token.kind() == TokenKind.DIRECTIVE;
    }

    String margin(int depth) {
        while (margins.size() <= depth) {
            margins.add(margins.isEmpty() ? "" : margins.get(margins.size() - 1) + options.indent());
        }
        return margins.get(depth);
    }

    private static int leadingWhitespace(String raw) {
        int at = 0;
        while (at < raw.length() && Character.isWhitespace(raw.charAt(at))) {
            at++;
        }
        return at;
    }

    private static int nextLineBreak(String text, int from) {
        int len = text.length();
        for (int i = from; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return len;
    }

    private static int advanceLineBreak(String text, int lineEnd) {
        if (lineEnd < text.length() && text.charAt(lineEnd) == '\r'
                && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }
}
