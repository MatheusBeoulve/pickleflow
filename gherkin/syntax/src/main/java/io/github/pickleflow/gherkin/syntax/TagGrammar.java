package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Extended Gherkin tag grammar over a {@link TokenCursor}: a group of tag lines into a {@link NodeKind#TAGS} node,
 * each tag's arguments, attributes, values and lists, and the problems of each, as the class
 * {@link GherkinSyntaxParser} describes. A tag whose grammar fails is reported once, at its first problem, and the
 * rest of its arguments kept in an error node.
 */
abstract class TagGrammar extends TokenCursor {

    /** Unwinds a tag whose grammar failed; the problem is reported already. */
    static final class TagFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        TagFailure() {
            super(null, null, false, false);
        }
    }

    /** What {@link #tags()} found: no tags, tags followed by what they may tag, or tags whose problem is reported. */
    static final int UNTAGGED = 0;
    static final int TAGGED = 1;
    static final int TAGS_REPORTED = 2;

    /**
     * How many lists and objects a tag value may nest, so no text can overflow the stack of the parser or of what walks
     * its tree.
     */
    static final int MAX_NESTING = 32;

    /** Where the tag group being read ends: the first token after it that is no tag syntax. */
    int groupEnd;
    /** The top-level tag being read, for problems about its end. */
    int currentTag;
    /** How many lists and objects the value being read is in. */
    private int nesting;

    TagGrammar(String text, GherkinDialects dialects, GherkinDialect defaultDialect,
               @Nullable KeywordTable[] tables, boolean tagText, TreeSink sink) {
        super(text, dialects, defaultDialect, tables, tagText, sink);
    }

    /** Reads the tags at the next token, if any, and checks what follows them. */
    int tags() {
        int next = peek();
        if (next < 0 || !kind(next).isTagSyntax()) {
            return UNTAGGED;
        }
        Diagnostic.Range group = tagGroup();
        next = peek();
        if (next < 0) {
            report(Problem.TAGS_WITHOUT_ELEMENT, group, null);
            return TAGS_REPORTED;
        }
        if (kind(next) == TokenKind.BACKGROUND_KEYWORD) {
            report(Problem.TAGS_ON_BACKGROUND, line(next), group);
            return TAGS_REPORTED;
        }
        if (!kind(next).isHeaderKeyword()) {
            report(Problem.TAGS_WITHOUT_ELEMENT, group, line(next));
            return TAGS_REPORTED;
        }
        return TAGGED;
    }

    /** Reads consecutive tag lines into a {@link NodeKind#TAGS} node; returns where they are. */
    Diagnostic.Range tagGroup() {
        int first = peek();
        int after = following(first);
        groupEnd = after < 0 ? tokenCount : after;
        int blockStart = start(first);
        int depth = 0;
        boolean lineStart = false;
        boolean openString = false;
        for (int i = first; i < groupEnd; i++) {
            TokenKind kind = kind(i);
            if (kind == TokenKind.NEWLINE) {
                lineStart = true;
            } else if (!kind.isTrivia()) {
                if (lineStart && depth <= 0) {
                    blockStart = start(i);
                }
                lineStart = false;
                depth += switch (kind) {
                    case LPAREN, LBRACKET, LBRACE -> 1;
                    case RPAREN, RBRACKET, RBRACE -> -1;
                    default -> 0;
                };
                openString |= kind == TokenKind.STRING && !closes(tokenAtIndex(i));
            }
        }
        int errorsBefore = errors.size();
        open(NodeKind.TAGS, first);
        tagList();
        close();
        if (!tagText && (depth > 0 || openString)) {
            int unclosed = blockStart;
            errors.subList(errorsBefore, errors.size()).removeIf(error -> error.offset() >= unclosed);
            report(Problem.TAG_NOT_CLOSED, new Diagnostic.Range(unclosed, groupTextEnd()), null);
        }
        return new Diagnostic.Range(start(first), groupTextEnd());
    }

    void tagText() {
        startFile();
        groupEnd = tokenCount;
        if (peek() >= 0) {
            open(NodeKind.TAGS, peek());
            tagList();
            close();
        }
        finish();
    }

    void tagList() {
        for (int next = nextTag(pos, true); next >= 0; next = nextTag(pos, true)) {
            if (kind(next) == TokenKind.TAG && !extended(next)) {
                open(NodeKind.TAG, next);
                bumpTo(next);
                close();
            } else if (kind(next) == TokenKind.TAG) {
                if (next > 0 && kind(next - 1) != TokenKind.WHITESPACE && kind(next - 1) != TokenKind.NEWLINE) {
                    report(Problem.TAGS_NOT_SEPARATED, token(next), null);
                }
                tag(next);
            } else {
                open(NodeKind.ERROR, next);
                for (int stray = next; stray >= 0 && kind(stray) != TokenKind.TAG; stray = nextTag(pos, true)) {
                    bumpTo(stray);
                }
                close();
                report(Problem.NOT_A_TAG, consumed(next), null, "text", text(next));
            }
        }
    }

    void tag(int name) {
        int depth = depth();
        currentTag = name;
        nesting = 0;
        open(NodeKind.TAG, name);
        bumpTo(name);
        if (tokenAtIndex(name).length() == 1) {
            report(Problem.TAG_WITHOUT_NAME, token(name), null);
        }
        try {
            int next = nextTag(pos, false);
            if (next >= 0 && kind(next) == TokenKind.LPAREN) {
                arguments(next);
            }
        } catch (TagFailure failure) {
            closeTo(depth + 1);
            skipArguments(name);
        }
        close();
    }

    /** After a failure, keeps the rest of the arguments of the tag at {@code name} in an error node. */
    void skipArguments(int name) {
        int open = 0;
        for (int i = name; i < pos; i++) {
            open += bracket(kind(i));
        }
        int next = nextTag(pos, false);
        if (open <= 0 || next < 0) {
            return;
        }
        open(NodeKind.ERROR, next);
        while (open > 0 && next >= 0) {
            open += bracket(kind(next));
            bumpTo(next);
            next = nextTag(pos, false);
        }
        close();
    }

    void arguments(int open) {
        attributeBody(NodeKind.ARGUMENTS, open, TokenKind.RPAREN, "RPAREN");
    }

    void object(int open) {
        attributeBody(NodeKind.OBJECT, open, TokenKind.RBRACE, "RBRACE");
    }

    private void attributeBody(NodeKind nodeKind, int open, TokenKind close, String closeName) {
        open(nodeKind, open);
        bumpTo(open);
        int next = nextTag(pos, false);
        if (next >= 0 && kind(next) == close) {
            bumpTo(next);
            close();
            return;
        }
        int after = next >= 0 ? nextTag(next + 1, false) : -1;
        boolean named = next >= 0 && kind(next) == TokenKind.WORD && after >= 0 && kind(after) == TokenKind.EQUALS;
        if (!named) {
            value();
            next = nextTag(pos, false);
            if (next >= 0 && kind(next) == TokenKind.COMMA) {
                bumpTo(next);
            }
            expect(close, closeName);
            close();
            return;
        }
        int firstKey = -1;
        Map<String, Integer> names = null;
        for (next = nextTag(pos, false); next < 0 || kind(next) != close; next = nextTag(pos, false)) {
            open(NodeKind.ATTRIBUTE, next);
            int key = expect(TokenKind.WORD, "WORD");
            expect(TokenKind.EQUALS, "EQUALS");
            value();
            close();
            if (firstKey < 0) {
                firstKey = key;
            } else {
                if (names == null) {
                    names = new HashMap<>();
                    names.put(text(firstKey), firstKey);
                }
                String keyName = text(key);
                Integer first = names.putIfAbsent(keyName, key);
                if (first != null) {
                    fail(Problem.ATTRIBUTE_REPEATED, token(key), token(first), "name", keyName);
                }
            }
            next = nextTag(pos, false);
            if (next < 0 || kind(next) != close) {
                expect(TokenKind.COMMA, "COMMA", closeName);
            }
        }
        bumpTo(next);
        close();
    }

    void value() {
        int next = nextTag(pos, false);
        if (next < 0) {
            failExpecting(Problem.TAG_INCOMPLETE, unfinishedTag(), List.of("VALUE"));
        }
        switch (kind(next)) {
            case STRING -> {
                try {
                    Literals.string(text(next));
                } catch (Literals.LiteralException e) {
                    int at = start(next) + e.offset();
                    Diagnostic.Range range = new Diagnostic.Range(at, at + e.length());
                    if (e.problem() == Problem.ESCAPE_INVALID) {
                        String escape = text(next).substring(e.offset(), e.offset() + e.length());
                        fail(e.problem(), range, null, "escape", escape);
                    }
                    fail(e.problem(), range, null);
                }
                bumpTo(next);
            }
            case NUMBER -> bumpTo(next);
            case LBRACKET, LBRACE -> {
                if (nesting == MAX_NESTING) {
                    fail(Problem.TAG_TOO_DEEP, token(next), null, "max", String.valueOf(MAX_NESTING));
                }
                nesting++;
                if (kind(next) == TokenKind.LBRACKET) {
                    list(next);
                } else {
                    object(next);
                }
                nesting--;
            }
            case WORD -> {
                if (tokenAtIndex(next).textEquals("null")) {
                    fail(Problem.NULL_VALUE, token(next), null);
                }
                bumpTo(next);
            }
            default -> failExpecting(Problem.UNEXPECTED_TOKEN, token(next), List.of("VALUE"), "found", shown(next));
        }
    }

    void list(int open) {
        open(NodeKind.LIST, open);
        bumpTo(open);
        int next = nextTag(pos, false);
        while (next < 0 || kind(next) != TokenKind.RBRACKET) {
            value();
            next = nextTag(pos, false);
            if (next < 0 || kind(next) != TokenKind.RBRACKET) {
                expect(TokenKind.COMMA, "COMMA", "RBRACKET");
                next = nextTag(pos, false);
            }
        }
        bumpTo(next);
        close();
    }

    /** Takes the next token, of {@code kind}; {@code expected} lists the kinds the problem names. */
    int expect(TokenKind kind, String... expected) {
        int next = nextTag(pos, false);
        if (next < 0) {
            failExpecting(Problem.TAG_INCOMPLETE, unfinishedTag(), List.of(expected));
        }
        if (kind(next) != kind) {
            failExpecting(Problem.UNEXPECTED_TOKEN, token(next), List.of(expected), "found", shown(next));
        }
        bumpTo(next);
        return next;
    }

    /**
     * The next token of the tag group from {@code from}, past whitespace, line breaks and comments (between tags,
     * and between the attributes of a tag written over several lines), and past directives between tags
     * ({@code topLevel}); {@code -1} at the end of the group.
     */
    int nextTag(int from, boolean topLevel) {
        for (int i = from; i < groupEnd; i++) {
            TokenKind kind = kind(i);
            if (kind != TokenKind.WHITESPACE && kind != TokenKind.NEWLINE && kind != TokenKind.COMMENT
                    && !(topLevel && kind.isTrivia())) {
                return i;
            }
        }
        return -1;
    }

    /** Where the tag group's text ends, whitespace after it excluded. */
    int groupTextEnd() {
        for (int i = groupEnd - 1; i >= 0; i--) {
            if (kind(i) != TokenKind.WHITESPACE && kind(i) != TokenKind.NEWLINE) {
                return tokens[i].end();
            }
        }
        return 0;
    }

    /** Reports {@code problem}, naming the token kinds {@code expected}, and stops reading the tag. */
    void failExpecting(Problem problem, Diagnostic.Range range, List<String> expected, String... arguments) {
        report(problem, range, null, Map.of("expected", expected), arguments);
        throw new TagFailure();
    }

    void fail(Problem problem, Diagnostic.Range range, Diagnostic.@Nullable Range related,
                      String... arguments) {
        report(problem, range, related, arguments);
        throw new TagFailure();
    }

    /** The tag being read, from its {@code @} to the end of the tag text. */
    Diagnostic.Range unfinishedTag() {
        return new Diagnostic.Range(start(currentTag), Math.max(groupTextEnd(), start(currentTag) + 1));
    }

    /** A token as an error message shows it: a tag or comment without its {@code @} or {@code #}. */
    String shown(int index) {
        String shown = text(index);
        return kind(index) == TokenKind.TAG || kind(index) == TokenKind.COMMENT ? shown.substring(1) : shown;
    }

    static int bracket(TokenKind kind) {
        return switch (kind) {
            case LPAREN, LBRACKET, LBRACE -> 1;
            case RPAREN, RBRACKET, RBRACE -> -1;
            default -> 0;
        };
    }

    /** Whether a string literal ends with its closing quote. */
    static boolean closes(SyntaxToken token) {
        String source = token.source();
        int at = token.offset();
        int end = token.end();
        char quote = source.charAt(at++);
        while (at < end) {
            char c = source.charAt(at);
            if (c == '\\') {
                at += 2;
            } else if (c == quote) {
                return at == end - 1;
            } else {
                at++;
            }
        }
        return false;
    }
}
