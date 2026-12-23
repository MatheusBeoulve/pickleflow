package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;

import java.util.List;
import java.util.Objects;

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
        return new FormatSession(tree, docStringLanguages, options).format();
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

    static void appendFormattedRow(StringBuilder out, String margin, List<String> row, int[] widths,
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

}
