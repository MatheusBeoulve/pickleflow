package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Formats Gherkin {@link SyntaxTree}s — valid or broken — with consistent indentation, blank-line spacing, aligned
 * tables, tag grouping/wrapping, and optional {@link DocStringLanguages} formatting. Misplaced text in
 * {@link NodeKind#ERROR} nodes, unclosed tables/DocStrings/tags, and comments are kept without failing.
 *
 * @since 0.1.0
 */
public final class GherkinFormatter {

    /**
     * Formatting options.
     *
     * @param indent        one indentation level (e.g. two spaces or a tab)
     * @param tagWrapColumn column past which multi-attribute annotation tags wrap across lines; {@code 0} disables
     *                      wrapping
     * @param lineSeparator line ending to write ({@code "\n"} or {@code "\r\n"})
     */
    public record Options(String indent, int tagWrapColumn, String lineSeparator) {

        /** Two spaces per level, wrap multi-attribute tags past column 100, {@code \n} line endings. */
        public static final Options DEFAULT = new Options("  ", 100, "\n");

        /**
         * @throws IllegalArgumentException if {@code indent} contains a line break, {@code tagWrapColumn < 0}, or
         *                                  {@code lineSeparator} is neither {@code "\n"} nor {@code "\r\n"}
         */
        public Options {
            Objects.requireNonNull(indent, "indent");
            if (indent.indexOf('\n') >= 0 || indent.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("Indent cannot contain line breaks");
            }
            if (tagWrapColumn < 0) {
                throw new IllegalArgumentException("tagWrapColumn must be >= 0: " + tagWrapColumn);
            }
            Objects.requireNonNull(lineSeparator, "lineSeparator");
            if (!lineSeparator.equals("\n") && !lineSeparator.equals("\r\n")) {
                throw new IllegalArgumentException("Line separator must be \\n or \\r\\n");
            }
        }

        /**
         * @param indent one indentation level
         * @return options with {@code indent}
         */
        public Options withIndent(String indent) {
            return new Options(indent, tagWrapColumn, lineSeparator);
        }

        /**
         * @param tagWrapColumn column limit before wrapping multi-attribute tags; {@code 0} disables wrapping
         * @return options with {@code tagWrapColumn}
         */
        public Options withTagWrapColumn(int tagWrapColumn) {
            return new Options(indent, tagWrapColumn, lineSeparator);
        }

        /**
         * @param lineSeparator {@code "\n"} or {@code "\r\n"}
         * @return options with {@code lineSeparator}
         */
        public Options withLineSeparator(String lineSeparator) {
            return new Options(indent, tagWrapColumn, lineSeparator);
        }

        /**
         * @param text source text whose line ending style should be kept
         * @return {@link #DEFAULT} using {@code "\r\n"} if {@code text} contains CRLF, else {@code "\n"}
         */
        public static Options preservingLineSeparator(String text) {
            Objects.requireNonNull(text, "text");
            return text.indexOf("\r\n") >= 0 ? DEFAULT.withLineSeparator("\r\n") : DEFAULT;
        }
    }

    private GherkinFormatter() {}

    /**
     * @param tree a syntax tree
     * @return the formatted text with {@link Options#DEFAULT}, keeping the text's line separator
     *         ({@link Options#preservingLineSeparator}), and no DocString language formatting
     */
    public static String format(SyntaxTree tree) {
        return format(tree, DocStringLanguages.none());
    }

    /**
     * @param tree               a syntax tree
     * @param docStringLanguages formats DocString contents whose content type is registered
     * @return the formatted text with {@link Options#DEFAULT}, keeping the text's line separator
     *         ({@link Options#preservingLineSeparator})
     */
    public static String format(SyntaxTree tree, DocStringLanguages docStringLanguages) {
        return format(tree, docStringLanguages, Options.preservingLineSeparator(tree.text()));
    }

    /**
     * @param tree               a syntax tree
     * @param docStringLanguages formats DocString contents whose content type is registered
     * @param options            formatting options
     * @return the formatted text
     */
    public static String format(SyntaxTree tree, DocStringLanguages docStringLanguages, Options options) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(docStringLanguages, "docStringLanguages");
        Objects.requireNonNull(options, "options");
        return new Session(tree, docStringLanguages, options).format();
    }

    /**
     * Formats escaped table rows with aligned columns.
     *
     * @param escapedRows   rows of already-escaped cell texts
     * @param margin        indentation prefix before each row
     * @param lineSeparator line ending appended after each row
     * @return the formatted table block
     */
    public static String formatTable(List<List<String>> escapedRows, String margin, String lineSeparator) {
        Objects.requireNonNull(escapedRows, "escapedRows");
        Objects.requireNonNull(margin, "margin");
        Objects.requireNonNull(lineSeparator, "lineSeparator");
        if (escapedRows.isEmpty()) {
            return "";
        }
        int columns = 0;
        for (List<String> row : escapedRows) {
            columns = Math.max(columns, row.size());
        }
        int[] widths = new int[columns];
        for (List<String> row : escapedRows) {
            for (int c = 0; c < row.size(); c++) {
                String value = row.get(c);
                widths[c] = Math.max(widths[c], value.codePointCount(0, value.length()));
            }
        }
        StringBuilder out = new StringBuilder();
        for (List<String> row : escapedRows) {
            appendFormattedRow(out, margin, row, widths, true, lineSeparator);
        }
        return out.toString();
    }

    private static void appendFormattedRow(StringBuilder out, String margin, List<String> row, int[] widths,
                                           boolean padMissingColumns, String eol) {
        out.append(margin).append('|');
        int count = padMissingColumns ? widths.length : row.size();
        for (int c = 0; c < count; c++) {
            String value = c < row.size() ? row.get(c) : "";
            int width = value.codePointCount(0, value.length());
            out.append(' ').append(value);
            for (int pad = widths[c] - width; pad > 0; pad--) {
                out.append(' ');
            }
            out.append(" |");
        }
        out.append(eol);
    }

    private static final class Session {

        private final SyntaxTree tree;
        private final DocStringLanguages docStringLanguages;
        private final Options options;
        private final String eol;
        private final StringBuilder out;
        private final List<String> margins = new ArrayList<>();

        Session(SyntaxTree tree, DocStringLanguages docStringLanguages, Options options) {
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
                        boolean separated = isSeparated(node, fileLevel, gap, emitted);
                        flushGapBeforeNode(gap, separated && emitted, commentDepth, childDepth);
                        gap.clear();
                        formatNode(node, childDepth);
                        emitted = true;
                    }
                }
            }
            if (!gap.isEmpty()) {
                flushTrailingGap(gap, emitted, commentDepth);
            }
        }

        private static boolean isSeparated(SyntaxNode node, boolean fileLevel, List<SyntaxToken> gap,
                                           boolean emitted) {
            if (!emitted) {
                return false;
            }
            if (fileLevel) {
                if (node.kind() == NodeKind.FEATURE) {
                    return true;
                }
                if (node.kind() == NodeKind.ERROR || node.kind() == NodeKind.TAGS) {
                    return hasBlankLine(gap) >= 0;
                }
                return false;
            }
            return switch (node.kind()) {
                case BACKGROUND, SCENARIO, RULE, EXAMPLES -> true;
                case TAGS, ERROR -> hasBlankLine(gap) >= 0;
                default -> false;
            };
        }

        private void flushGapBeforeNode(List<SyntaxToken> gap, boolean separated, int beforeBlankDepth,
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
            int split = lastBlankLineEnd(gap);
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

        private void flushTrailingGap(List<SyntaxToken> gap, boolean emitted, int commentDepth) {
            boolean needBlank = emitted && hasBlankLineBeforeComment(gap);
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

        private static int hasBlankLine(List<SyntaxToken> gap) {
            int newlines = 0;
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

        private static int lastBlankLineEnd(List<SyntaxToken> gap) {
            int newlines = 0;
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

        private static boolean hasBlankLineBeforeComment(List<SyntaxToken> gap) {
            int newlines = 0;
            for (SyntaxToken token : gap) {
                if (token.kind() == TokenKind.NEWLINE) {
                    newlines++;
                } else if (isCommentOrDirective(token)) {
                    return newlines >= 2;
                }
            }
            return false;
        }

        private void formatNode(SyntaxNode node, int depth) {
            switch (node.kind()) {
                case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> formatElement(node, depth);
                case DESCRIPTION -> formatDescription(node, depth);
                case STEP -> formatStep(node, depth);
                case DATA_TABLE -> formatDataTable(node, depth);
                case DOC_STRING -> formatDocString(node, depth);
                case TAGS -> formatTags(node, depth);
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
                        formatTags(inner, depth);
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
                        appendFormattedRow(out, m, cells, widths, false, eol);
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

        private void formatTags(SyntaxNode tagsNode, int depth) {
            if (tagsNode.rawChildren().length == 0) {
                return;
            }
            if (isBrokenTags(tagsNode)) {
                reindentNodeLines(tagsNode, depth);
                return;
            }
            String m = margin(depth);
            List<String> plainFlags = new ArrayList<>();
            boolean lineOpen = false;
            int lastTagLine = -1;
            for (SyntaxElement child : tagsNode.rawChildren()) {
                switch (child) {
                    case SyntaxNode inner -> {
                        if (inner.kind() != NodeKind.TAG) {
                            if (lineOpen) {
                                out.append(eol);
                                lineOpen = false;
                            }
                            flushFlags(plainFlags, m);
                            formatNode(inner, depth);
                            lastTagLine = -1;
                            continue;
                        }
                        SyntaxNode args = inner.node(NodeKind.ARGUMENTS);
                        if (args == null) {
                            if (lineOpen) {
                                out.append(eol);
                                lineOpen = false;
                            }
                            SyntaxToken tagToken = inner.token(TokenKind.TAG);
                            if (tagToken != null) {
                                plainFlags.add(tagToken.text());
                                lastTagLine = tree.line(inner.end() - 1);
                            }
                        } else {
                            if (lineOpen) {
                                out.append(eol);
                                lineOpen = false;
                            }
                            flushFlags(plainFlags, m);
                            if (hasComment(inner)) {
                                formatCommentedTag(inner, depth);
                                lastTagLine = tree.line(inner.end() - 1);
                            } else {
                                out.append(formatAnnotationTag(inner, m));
                                lineOpen = true;
                                lastTagLine = tree.line(inner.end() - 1);
                            }
                        }
                    }
                    case SyntaxToken token -> {
                        if (isCommentOrDirective(token)) {
                            int commentLine = tree.line(token.offset());
                            if (lineOpen) {
                                if (commentLine == lastTagLine) {
                                    out.append(' ');
                                    token.appendTo(out);
                                    out.append(eol);
                                } else {
                                    out.append(eol);
                                    appendComment(token, depth);
                                }
                                lineOpen = false;
                            } else if (!plainFlags.isEmpty()) {
                                if (commentLine == lastTagLine) {
                                    out.append(m).append(String.join(" ", plainFlags)).append(' ');
                                    token.appendTo(out);
                                    out.append(eol);
                                    plainFlags.clear();
                                } else {
                                    flushFlags(plainFlags, m);
                                    appendComment(token, depth);
                                }
                            } else {
                                appendComment(token, depth);
                            }
                            lastTagLine = -1;
                        }
                    }
                }
            }
            if (lineOpen) {
                out.append(eol);
            }
            flushFlags(plainFlags, m);
        }

        private void flushFlags(List<String> flags, String m) {
            if (!flags.isEmpty()) {
                out.append(m).append(String.join(" ", flags)).append(eol);
                flags.clear();
            }
        }

        private String formatAnnotationTag(SyntaxNode tag, String m) {
            SyntaxToken nameToken = tag.token(TokenKind.TAG);
            String name = nameToken != null ? nameToken.text() : "@";
            SyntaxNode args = tag.node(NodeKind.ARGUMENTS);
            if (args == null) {
                return m + name;
            }
            List<SyntaxNode> attributes = args.nodes(NodeKind.ATTRIBUTE);
            if (attributes.isEmpty()) {
                SyntaxElement loneValue = firstArgumentValue(args);
                if (loneValue == null) {
                    return m + name + "()";
                }
                return m + name + "(" + formatTagValue(loneValue) + ")";
            }
            List<String> formattedAttrs = new ArrayList<>(attributes.size());
            for (SyntaxNode attr : attributes) {
                formattedAttrs.add(formatAttribute(attr));
            }
            String single = m + name + "(" + String.join(", ", formattedAttrs) + ")";
            int wrap = options.tagWrapColumn();
            if (wrap == 0 || attributes.size() < 2 || single.length() <= wrap) {
                return single;
            }
            StringBuilder wrapped = new StringBuilder();
            String innerMargin = m + options.indent();
            wrapped.append(m).append(name).append('(').append(eol);
            for (int i = 0; i < formattedAttrs.size(); i++) {
                wrapped.append(innerMargin).append(formattedAttrs.get(i));
                if (i + 1 < formattedAttrs.size()) {
                    wrapped.append(',');
                }
                wrapped.append(eol);
            }
            wrapped.append(m).append(')');
            return wrapped.toString();
        }

        private String formatAttribute(SyntaxNode attribute) {
            SyntaxToken key = attribute.token(TokenKind.WORD);
            String name = key != null ? key.text() : "";
            SyntaxElement value = attributeValue(attribute);
            return value != null ? name + " = " + formatTagValue(value) : name;
        }

        private String formatTagValue(SyntaxElement element) {
            return switch (element) {
                case SyntaxToken token -> token.text();
                case SyntaxNode node when node.kind() == NodeKind.LIST -> formatTagList(node);
                case SyntaxNode node when node.kind() == NodeKind.OBJECT -> formatTagObject(node);
                case SyntaxNode node -> node.text().strip();
            };
        }

        private String formatTagList(SyntaxNode list) {
            List<String> items = new ArrayList<>();
            for (SyntaxElement child : list.rawChildren()) {
                if (isTagValueElement(child)) {
                    items.add(formatTagValue(child));
                }
            }
            return "[" + String.join(", ", items) + "]";
        }

        private String formatTagObject(SyntaxNode object) {
            List<SyntaxNode> attributes = object.nodes(NodeKind.ATTRIBUTE);
            if (attributes.isEmpty()) {
                SyntaxElement loneValue = firstArgumentValue(object);
                return loneValue == null ? "{}" : "{ " + formatTagValue(loneValue) + " }";
            }
            List<String> formattedAttrs = new ArrayList<>(attributes.size());
            for (SyntaxNode attr : attributes) {
                formattedAttrs.add(formatAttribute(attr));
            }
            return "{ " + String.join(", ", formattedAttrs) + " }";
        }

        private static @Nullable SyntaxElement firstArgumentValue(SyntaxNode arguments) {
            for (SyntaxElement child : arguments.rawChildren()) {
                if (isTagValueElement(child)) {
                    return child;
                }
            }
            return null;
        }

        private static @Nullable SyntaxElement attributeValue(SyntaxNode attribute) {
            boolean afterEquals = false;
            for (SyntaxElement child : attribute.rawChildren()) {
                if (afterEquals && isTagValueElement(child)) {
                    return child;
                }
                if (child instanceof SyntaxToken token && token.kind() == TokenKind.EQUALS) {
                    afterEquals = true;
                }
            }
            return null;
        }

        private static boolean isTagValueElement(SyntaxElement element) {
            return switch (element) {
                case SyntaxToken token -> token.kind() == TokenKind.STRING || token.kind() == TokenKind.NUMBER
                        || token.kind() == TokenKind.WORD;
                case SyntaxNode node -> node.kind() == NodeKind.LIST || node.kind() == NodeKind.OBJECT;
            };
        }

        private static boolean isBrokenTags(SyntaxNode tagsNode) {
            if (TagNodes.hasError(tagsNode)) {
                return true;
            }
            return hasBrokenTagPart(tagsNode);
        }

        private static boolean hasBrokenTagPart(SyntaxNode node) {
            if (node.kind() == NodeKind.ARGUMENTS && node.token(TokenKind.RPAREN) == null) {
                return true;
            }
            if (node.kind() == NodeKind.LIST && node.token(TokenKind.RBRACKET) == null) {
                return true;
            }
            if (node.kind() == NodeKind.OBJECT && node.token(TokenKind.RBRACE) == null) {
                return true;
            }
            if (node.kind() == NodeKind.ATTRIBUTE && attributeValue(node) == null) {
                return true;
            }
            for (SyntaxElement child : node.rawChildren()) {
                switch (child) {
                    case SyntaxToken token -> {
                        if (token.kind() == TokenKind.TAG && token.length() <= 1) {
                            return true;
                        }
                        if (token.kind() == TokenKind.STRING && !TagGrammar.closes(token)) {
                            return true;
                        }
                    }
                    case SyntaxNode inner -> {
                        if (hasBrokenTagPart(inner)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        private static boolean hasComment(SyntaxNode node) {
            for (SyntaxElement child : node.rawChildren()) {
                switch (child) {
                    case SyntaxToken token -> {
                        if (isCommentOrDirective(token)) {
                            return true;
                        }
                    }
                    case SyntaxNode inner -> {
                        if (hasComment(inner)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * A tag with comments between its attributes, which cannot be reprinted without losing them: its line breaks
         * and comments stay, spaces inside a line become one, and each line is indented by the brackets open before
         * it, a line starting with a closing bracket one level less.
         */
        private void formatCommentedTag(SyntaxNode tag, int depth) {
            StringBuilder line = new StringBuilder();
            int open = 0;
            int lineDepth = 0;
            boolean lineStarted = false;
            boolean space = false;
            for (SyntaxToken token : tag.tokens()) {
                TokenKind kind = token.kind();
                if (kind == TokenKind.NEWLINE) {
                    out.append(margin(depth + lineDepth)).append(line).append(eol);
                    line.setLength(0);
                    lineStarted = false;
                    space = false;
                    continue;
                }
                if (kind == TokenKind.WHITESPACE) {
                    space = lineStarted;
                    continue;
                }
                boolean closer = kind == TokenKind.RPAREN || kind == TokenKind.RBRACKET || kind == TokenKind.RBRACE;
                if (!lineStarted) {
                    lineDepth = closer ? Math.max(open - 1, 0) : open;
                    lineStarted = true;
                } else if (space || kind == TokenKind.COMMENT) {
                    line.append(' ');
                }
                token.appendTo(line);
                space = false;
                if (kind == TokenKind.LPAREN || kind == TokenKind.LBRACKET || kind == TokenKind.LBRACE) {
                    open++;
                } else if (closer) {
                    open = Math.max(open - 1, 0);
                }
            }
            if (lineStarted) {
                out.append(margin(depth + lineDepth)).append(line).append(eol);
            }
        }

        private void reindentNodeLines(SyntaxNode node, int depth) {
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

        private void appendComment(SyntaxToken token, int depth) {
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

        private static boolean isCommentOrDirective(SyntaxToken token) {
            return token.kind() == TokenKind.COMMENT || token.kind() == TokenKind.DIRECTIVE;
        }

        private String margin(int depth) {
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
}
