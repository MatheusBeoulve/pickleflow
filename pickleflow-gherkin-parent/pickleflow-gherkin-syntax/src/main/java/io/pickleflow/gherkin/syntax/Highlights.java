package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.step.StepMatcher;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * What to color where: the tokens of a tree, with the placeholders, expressions and outline parameters inside them
 * colored on top, as non-overlapping runs on one line each (what LSP semantic tokens and editor highlighters take).
 * Line breaks and the whitespace starting a line have no run.
 *
 * @since 0.1.0
 */
public final class Highlights {

    /** What a run is. */
    public enum Kind {
        /** A header or step keyword. */
        KEYWORD,
        /** The name after a header keyword. */
        NAME,
        /** A description line. */
        DESCRIPTION,
        /** A step's text. */
        STEP_TEXT,
        /** A colon, pipe, bracket, comma or equals sign. */
        PUNCTUATION,
        /** A tag's {@code @name}. */
        TAG,
        /** A tag attribute's name. */
        TAG_ATTRIBUTE,
        /** A quoted tag value. */
        STRING,
        /** A number tag value. */
        NUMBER,
        /** Any other word of a tag line. */
        WORD,
        /** A comment. */
        COMMENT,
        /** A {@code # language:} or {@code # extended:} directive. */
        DIRECTIVE,
        /** A table cell. */
        CELL,
        /** A DocString fence. */
        DOCSTRING_FENCE,
        /** A DocString's content type. */
        DOCSTRING_CONTENT_TYPE,
        /** A DocString line, when no injected language colors it. */
        DOCSTRING_TEXT,
        /** A {@code ${...}} placeholder. */
        PLACEHOLDER,
        /** A {@code #{...}} expression. */
        EXPRESSION,
        /** A {@code <column>} outline parameter. */
        OUTLINE_PARAMETER,
        /** A matched parameter argument inside step text. */
        STEP_ARGUMENT
    }

    /**
     * A run of one kind, within one line.
     *
     * @param kind   what it is
     * @param offset where it starts
     * @param end    where it ends, after {@code offset}
     */
    public record Highlight(Kind kind, int offset, int end) {

        /**
         * @throws IllegalArgumentException if the range is empty
         */
        public Highlight {
            Objects.requireNonNull(kind, "kind");
            if (offset < 0 || end <= offset) {
                throw new IllegalArgumentException("Not a run: " + offset + ".." + end);
            }
        }
    }

    private static final Kind[] KINDS = Kind.values();

    private Highlights() {}

    /**
     * Computes syntax highlight runs across {@code tree} with placeholders, expressions, and outline parameters.
     *
     * @param tree       a syntax tree
     * @param values     its placeholders and expressions, at offsets in its text
     * @param parameters its outline parameters
     * @return the runs, in text order
     */
    public static List<Highlight> of(SyntaxTree tree, List<ValueSpan> values, List<OutlineParameter> parameters) {
        return of(tree, values, parameters, List.of());
    }

    /**
     * Computes syntax highlight runs across {@code tree} with matched step arguments, placeholders, expressions, and
     * outline parameters.
     *
     * @param tree          a syntax tree
     * @param values        its placeholders and expressions, at offsets in its text
     * @param parameters    its outline parameters
     * @param stepArguments matched step parameter arguments inside step text
     * @return the runs, in text order
     */
    @SuppressWarnings("EnumOrdinal") // compact byte[] paint table indexed by KINDS[code - 1]
    public static List<Highlight> of(SyntaxTree tree, List<ValueSpan> values, List<OutlineParameter> parameters,
                                     List<StepMatcher.Span> stepArguments) {
        String text = tree.text();
        int len = text.length();
        byte[] paint = new byte[len];
        paint(tree.root(), false, paint);
        byte stepArgCode = (byte) (Kind.STEP_ARGUMENT.ordinal() + 1);
        for (StepMatcher.Span arg : stepArguments) {
            if (arg.offset() < arg.end()) {
                fill(paint, arg.offset(), arg.end(), stepArgCode);
            }
        }
        byte placeholderCode = (byte) (Kind.PLACEHOLDER.ordinal() + 1);
        byte expressionCode = (byte) (Kind.EXPRESSION.ordinal() + 1);
        for (ValueSpan span : values) {
            fill(paint, span.start(), span.end(),
                    span.kind() == ValueSpan.Kind.PLACEHOLDER ? placeholderCode : expressionCode);
        }
        byte paramCode = (byte) (Kind.OUTLINE_PARAMETER.ordinal() + 1);
        for (OutlineParameter parameter : parameters) {
            fill(paint, parameter.offset(), parameter.end(), paramCode);
        }
        List<Highlight> highlights = new ArrayList<>();
        boolean lineStart = true;
        int at = 0;
        while (at < len) {
            char c = text.charAt(at);
            if (isBreak(c)) {
                lineStart = true;
                at++;
                continue;
            }
            if (lineStart && (c == ' ' || c == '\t' || Character.isWhitespace(c))) {
                at++;
                continue;
            }
            lineStart = false;
            byte code = paint[at];
            if (code == 0) {
                at++;
                continue;
            }
            int end = at + 1;
            while (end < len && paint[end] == code && !isBreak(text.charAt(end))) {
                end++;
            }
            highlights.add(new Highlight(KINDS[code - 1], at, end));
            at = end;
        }
        return highlights;
    }

    @SuppressWarnings("EnumOrdinal") // compact byte[] paint table indexed by KINDS[code - 1]
    private static void paint(SyntaxNode node, boolean description, byte[] paint) {
        boolean afterEquals = false;
        boolean inAttribute = node.kind() == NodeKind.ATTRIBUTE;
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxNode inner -> paint(inner, inner.kind() == NodeKind.DESCRIPTION, paint);
                case SyntaxToken token -> {
                    Kind kind = kind(token, description, inAttribute && !afterEquals);
                    if (kind != null) {
                        fill(paint, token.offset(), token.end(), (byte) (kind.ordinal() + 1));
                    }
                    afterEquals |= token.kind() == TokenKind.EQUALS;
                }
            }
        }
    }

    private static @Nullable Kind kind(SyntaxToken token, boolean description, boolean attributeName) {
        TokenKind kind = token.kind();
        if (kind.isHeaderKeyword() || kind.isStepKeyword()) {
            return Kind.KEYWORD;
        }
        return switch (kind) {
            case WHITESPACE, NEWLINE -> null;
            case COMMENT -> Kind.COMMENT;
            case DIRECTIVE -> Kind.DIRECTIVE;
            case TEXT -> description ? Kind.DESCRIPTION : Kind.STEP_TEXT;
            case NAME -> Kind.NAME;
            case STEP_TEXT -> Kind.STEP_TEXT;
            case CELL -> Kind.CELL;
            case DOCSTRING_FENCE -> Kind.DOCSTRING_FENCE;
            case DOCSTRING_CONTENT_TYPE -> Kind.DOCSTRING_CONTENT_TYPE;
            case DOCSTRING_TEXT -> Kind.DOCSTRING_TEXT;
            case TAG -> Kind.TAG;
            case STRING -> Kind.STRING;
            case NUMBER -> Kind.NUMBER;
            case WORD -> attributeName ? Kind.TAG_ATTRIBUTE : Kind.WORD;
            default -> Kind.PUNCTUATION;
        };
    }

    private static void fill(byte[] paint, int start, int end, byte code) {
        int from = Math.max(0, start);
        int to = Math.min(end, paint.length);
        if (from < to) {
            Arrays.fill(paint, from, to, code);
        }
    }

    private static boolean isBreak(char c) {
        return c == '\n' || c == '\r';
    }
}
