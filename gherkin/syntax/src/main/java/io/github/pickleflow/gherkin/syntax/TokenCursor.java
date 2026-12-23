package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * One parse's tokens, read once, and the tree and problems built through a {@link TreeSink}: what the grammars share.
 * Significant tokens are taken with {@link #bumpTo}; the trivia before them joins the node open then, or its parent when
 * a node opens ({@link #open}) or an element is marked ({@link #mark}).
 */
abstract class TokenCursor {

    final String text;
    final GherkinDialects dialects;
    final boolean tagText;
    final SyntaxToken[] tokens;
    private final boolean[] extended;
    final int tokenCount;
    private int[] featureTokenIndices = new int[4];
    private GherkinDialect[] featureTokenDialects = new GherkinDialect[4];
    private int featureCount;
    private int[] directiveIndices = new int[4];
    private int directiveCount;

    final TreeSink sink;
    final List<Diagnostic> errors = new ArrayList<>();
    private int openDepth;
    int pos;
    private int nextSignificant;
    private int cachedFollowingIndex = -1;
    private int cachedFollowingResult = -1;
    /** The end of the last significant token added to the tree. */
    int lastEnd;

    TokenCursor(String text, GherkinDialects dialects, GherkinDialect defaultDialect,
                @Nullable KeywordTable[] tables, boolean tagText, TreeSink sink) {
        this.text = text;
        this.dialects = dialects;
        this.tagText = tagText;
        this.sink = sink;
        GherkinLexer lexer = new GherkinLexer(dialects, defaultDialect, tables);
        lexer.start(text, 0, text.length(), tagText ? GherkinLexer.TAG_TEXT_STATE : GherkinLexer.INITIAL_STATE);
        int cap = Math.max(16, text.length() / 6);
        SyntaxToken[] toks = new SyntaxToken[cap];
        boolean[] ext = new boolean[cap];
        int count = 0;
        for (TokenKind kind = lexer.tokenKind(); kind != null; lexer.advance(), kind = lexer.tokenKind()) {
            if (count == toks.length) {
                int newCap = toks.length * 2;
                SyntaxToken[] grown = new SyntaxToken[newCap];
                System.arraycopy(toks, 0, grown, 0, count);
                toks = grown;
                ext = Arrays.copyOf(ext, newCap);
            }
            toks[count] = new SyntaxToken(kind, text, lexer.tokenStart(), lexer.tokenEnd());
            ext[count] = lexer.extended();
            if (kind == TokenKind.FEATURE_KEYWORD) {
                recordFeature(count, lexer.dialect());
            } else if (kind == TokenKind.DIRECTIVE) {
                recordDirective(count);
            }
            count++;
        }
        this.tokens = toks;
        this.extended = ext;
        this.tokenCount = count;
        this.nextSignificant = findSignificant(0);
    }

    private void recordFeature(int tokenIndex, GherkinDialect dialect) {
        if (featureCount == featureTokenIndices.length) {
            int newCap = featureTokenIndices.length * 2;
            featureTokenIndices = Arrays.copyOf(featureTokenIndices, newCap);
            GherkinDialect[] grown = new GherkinDialect[newCap];
            System.arraycopy(featureTokenDialects, 0, grown, 0, featureCount);
            featureTokenDialects = grown;
        }
        featureTokenIndices[featureCount] = tokenIndex;
        featureTokenDialects[featureCount] = dialect;
        featureCount++;
    }

    private void recordDirective(int tokenIndex) {
        if (directiveCount == directiveIndices.length) {
            directiveIndices = Arrays.copyOf(directiveIndices, directiveIndices.length * 2);
        }
        directiveIndices[directiveCount++] = tokenIndex;
    }

    private int findSignificant(int from) {
        for (int i = from; i < tokenCount; i++) {
            if (!tokens[i].kind().isTrivia()) {
                return i;
            }
        }
        return -1;
    }

    /** The index of the next significant token, or {@code -1}. */
    int peek() {
        return nextSignificant;
    }

    int significantAfter(int index) {
        return index == pos - 1 ? nextSignificant : findSignificant(index + 1);
    }

    @Nullable TokenKind peekKind() {
        return nextSignificant < 0 ? null : tokens[nextSignificant].kind();
    }

    boolean atStep() {
        TokenKind next = peekKind();
        return next != null && next.isStepKeyword();
    }

    /** The first token after the tags at {@code index} that is neither trivia nor tag syntax, or {@code -1}. */
    int following(int index) {
        if (index == cachedFollowingIndex) {
            return cachedFollowingResult;
        }
        int result = -1;
        for (int i = index; i < tokenCount; i++) {
            TokenKind kind = tokens[i].kind();
            if (!kind.isTrivia() && !kind.isTagSyntax()) {
                result = i;
                break;
            }
        }
        cachedFollowingIndex = index;
        cachedFollowingResult = result;
        return result;
    }

    void bump() {
        bumpTo(peek());
    }

    void bumpIf(TokenKind kind) {
        if (peekKind() == kind) {
            bump();
        }
    }

    void startFile() {
        sink.open(NodeKind.FILE);
        openDepth = 1;
    }

    /** Opens a node whose first token is at {@code index}, the trivia before it left to the current node. */
    void open(NodeKind kind, int index) {
        emitTriviaTo(index);
        sink.open(kind);
        openDepth++;
    }

    void openAt(int mark, NodeKind kind) {
        sink.openAt(mark, kind);
        openDepth++;
    }

    /** Marks where the next element starts, the trivia before it left to the current node. */
    int mark() {
        int next = peek();
        emitTriviaTo(next < 0 ? tokenCount : next);
        return sink.mark();
    }

    void drop(int mark) {
        sink.drop(mark);
    }

    void close() {
        sink.close();
        openDepth--;
    }

    int depth() {
        return openDepth;
    }

    void closeTo(int targetDepth) {
        while (openDepth > targetDepth) {
            close();
        }
    }

    void emitTriviaTo(int index) {
        for (; pos < index; pos++) {
            sink.token(tokens[pos]);
        }
        if (nextSignificant >= 0 && pos > nextSignificant) {
            nextSignificant = findSignificant(pos);
        }
    }

    /** Adds the trivia before {@code index} and the token at it to the tree. */
    void bumpTo(int index) {
        emitTriviaTo(index);
        SyntaxToken token = tokens[index];
        sink.token(token);
        lastEnd = token.end();
        pos = index + 1;
        if (nextSignificant >= 0 && pos > nextSignificant) {
            nextSignificant = findSignificant(pos);
        }
    }

    boolean breakBetween(int from, int to) {
        for (int i = from; i < to; i++) {
            if (tokens[i].kind() == TokenKind.NEWLINE) {
                return true;
            }
        }
        return false;
    }

    void finish() {
        closeTo(1);
        for (; pos < tokenCount; pos++) {
            sink.token(tokens[pos]);
        }
        nextSignificant = -1;
        errors.sort(Comparator.comparingInt(Diagnostic::offset));
        for (Diagnostic error : errors) {
            sink.diagnostic(error);
        }
        close();
    }

    void report(Problem problem, Diagnostic.Range range, Diagnostic.@Nullable Range related,
                String... arguments) {
        report(problem, range, related, Map.of(), arguments);
    }

    /** Reports {@code problem}, described by text {@code arguments} and list arguments {@code lists}. */
    void report(Problem problem, Diagnostic.Range range, Diagnostic.@Nullable Range related,
                Map<String, List<String>> lists, String... arguments) {
        errors.add(new Diagnostic(problem, Diagnostic.argumentMap(arguments), range.offset(), range.end(),
                related != null ? List.of(related) : List.of(), problem.severity(), lists));
    }

    Diagnostic.Range token(int index) {
        SyntaxToken token = tokens[index];
        return new Diagnostic.Range(token.offset(), token.end());
    }

    /** The line from the token at {@code index} to its last significant token. */
    Diagnostic.Range line(int index) {
        int end = tokens[index].end();
        for (int i = index; i < tokenCount && tokens[i].kind() != TokenKind.NEWLINE; i++) {
            if (!tokens[i].kind().isTrivia()) {
                end = tokens[i].end();
            }
        }
        return new Diagnostic.Range(tokens[index].offset(), end);
    }

    /** From the token at {@code index} to the last significant token taken since. */
    Diagnostic.Range consumed(int index) {
        return new Diagnostic.Range(tokens[index].offset(), Math.max(lastEnd, tokens[index].end()));
    }

    SyntaxToken tokenAtIndex(int index) {
        return tokens[index];
    }

    TokenKind kind(int index) {
        return tokens[index].kind();
    }

    String text(int index) {
        return tokens[index].text();
    }

    int start(int index) {
        return tokens[index].offset();
    }

    boolean extended(int index) {
        return extended[index];
    }

    GherkinDialect featureDialect(int tokenIndex) {
        int found = Arrays.binarySearch(featureTokenIndices, 0, featureCount, tokenIndex);
        if (found < 0) {
            throw new IllegalStateException("No dialect recorded for token " + tokenIndex);
        }
        return featureTokenDialects[found];
    }

    int directiveCount() {
        return directiveCount;
    }

    int directiveAt(int index) {
        return directiveIndices[index];
    }

    static boolean isScenario(@Nullable TokenKind kind) {
        return kind == TokenKind.SCENARIO_KEYWORD || kind == TokenKind.SCENARIO_OUTLINE_KEYWORD;
    }

    static boolean isArgument(@Nullable TokenKind kind) {
        return kind == TokenKind.PIPE || kind == TokenKind.DOCSTRING_FENCE;
    }
}
