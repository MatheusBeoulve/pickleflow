package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Extracts human prose ranges (titles, descriptions, step text, and regular comments) suitable for spellchecking,
 * excluding {@code ${...}} / {@code #{...}} dynamic value spans, Scenario Outline {@code <placeholders>}, tag names,
 * and tag attribute keys.
 *
 * @since 0.1.0
 */
public final class ProseRanges {

    /**
     * A non-empty slice of natural-language text inside a document.
     *
     * @param offset 0-based UTF-16 start offset
     * @param end    0-based UTF-16 end offset (strictly greater than {@code offset})
     */
    public record Range(int offset, int end) {

        /**
         * @throws IllegalArgumentException if range is empty or invalid
         */
        public Range {
            if (offset < 0 || end <= offset) {
                throw new IllegalArgumentException("Invalid prose range: " + offset + ".." + end);
            }
        }
    }

    private ProseRanges() {}

    /**
     * Computes spellcheckable prose ranges in {@code tree}, subtracting embedded {@link ValueSyntax} spans and
     * {@code <placeholder>} tokens.
     *
     * @param tree        a parsed syntax tree
     * @param valueSyntax placeholder/expression delimiters to exclude from prose
     * @return non-overlapping prose ranges in document order
     */
    public static List<Range> of(SyntaxTree tree, ValueSyntax valueSyntax) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(valueSyntax, "valueSyntax");
        List<Range> ranges = new ArrayList<>();
        collect(tree.root(), tree.text(), valueSyntax, ranges);
        return List.copyOf(ranges);
    }

    private static void collect(SyntaxNode node, String source, ValueSyntax valueSyntax, List<Range> out) {
        if (node.kind() == NodeKind.TAGS || node.kind() == NodeKind.DOC_STRING || node.kind() == NodeKind.DATA_TABLE) {
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token -> {
                    TokenKind kind = token.kind();
                    if (kind == TokenKind.NAME || kind == TokenKind.TEXT
                            || kind == TokenKind.STEP_TEXT || kind == TokenKind.COMMENT) {
                        addTokenProse(token, source, valueSyntax, out);
                    }
                }
                case SyntaxNode inner -> collect(inner, source, valueSyntax, out);
            }
        }
    }

    private static void addTokenProse(SyntaxToken token, String source, ValueSyntax valueSyntax, List<Range> out) {
        int tokenStart = token.offset();
        int tokenEnd = token.end();
        if (token.kind() == TokenKind.COMMENT) {
            if (tokenStart < tokenEnd && source.charAt(tokenStart) == '#') {
                tokenStart++;
            }
        }
        if (tokenStart >= tokenEnd) {
            return;
        }
        String slice = source.substring(tokenStart, tokenEnd);
        List<int[]> exclusions = new ArrayList<>();
        for (ValueSpan span : valueSyntax.find(slice)) {
            if (span.end() > span.start()) {
                exclusions.add(new int[]{tokenStart + span.start(), tokenStart + span.end()});
            }
        }
        for (OutlineParameter param : OutlineParameter.find(slice)) {
            if (param.end() > param.offset()) {
                exclusions.add(new int[]{tokenStart + param.offset(), tokenStart + param.end()});
            }
        }
        if (exclusions.isEmpty()) {
            addTrimmedRange(source, tokenStart, tokenEnd, out);
            return;
        }
        exclusions.sort(Comparator.comparingInt(a -> a[0]));
        int cursor = tokenStart;
        for (int[] excluded : exclusions) {
            int exStart = Math.max(cursor, excluded[0]);
            if (cursor < exStart) {
                addTrimmedRange(source, cursor, exStart, out);
            }
            cursor = Math.max(cursor, excluded[1]);
        }
        if (cursor < tokenEnd) {
            addTrimmedRange(source, cursor, tokenEnd, out);
        }
    }

    private static void addTrimmedRange(String source, int start, int end, List<Range> out) {
        int s = start;
        int e = end;
        while (s < e && Character.isWhitespace(source.charAt(s))) {
            s++;
        }
        while (e > s && Character.isWhitespace(source.charAt(e - 1))) {
            e--;
        }
        if (s < e) {
            out.add(new Range(s, e));
        }
    }
}
