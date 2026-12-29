// CHECKSTYLE.OFF: FileLength one lexing state - the token queue, the cursor and the packed state word - is shared
// by every method; split, each part would pass it around or reach back into it, on the lexer's hot path

package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Splits Gherkin text into {@link TokenKind tokens}, every character in exactly one, without ever failing: what is
 * malformed is still tokenized, and {@link GherkinSyntaxParser} says what is wrong with it.
 *
 * <p>A line is read by its first word: a comment, tags, a header, a table row, a DocString fence, a step, or else
 * free text, in the keywords of the dialect in effect. {@code # language: xx} and {@code # extended: true} take
 * effect at the next {@code Feature:} line (and its tags), and stay in effect for the features after it until
 * changed. In Extended Gherkin a tag may span lines until its brackets and quotes are closed; a line that opens with
 * a header keyword ends a tag left open.</p>
 *
 * <p>The lexer is used as an iterator, as editors drive one: {@link #start(CharSequence, int, int, int)}, then
 * {@link #tokenKind()} and its range until it is {@code null}, calling {@link #advance()}. It can restart at any
 * token it produced, given that token's {@link #state()} and the same text before it; tokens started from
 * {@link #INITIAL_STATE} at the start of a line need nothing before them. A lexer is not thread-safe.</p>
 *
 * @since 0.1.0
 */
public final class GherkinLexer {

    /** The state at the start of a text: no block open, the default dialect, standard Gherkin. */
    public static final int INITIAL_STATE = 0;

    // State bits: what the line a token is on starts in.
    private static final int BLOCK = 0b11;
    private static final int DOC_STRING = 1;
    private static final int TAG_BLOCK = 2;
    private static final int TAG_TEXT = 3;
    private static final int BACKTICKS = 1 << 2;
    private static final int DEPTH_SHIFT = 3;
    private static final int DEPTH_BITS = 0x1F;
    private static final int QUOTE_SHIFT = 8;
    private static final int EXTENDED = 1 << 10;
    private static final int PENDING_EXTENDED_SHIFT = 11;
    private static final int DIALECT_SHIFT = 13;
    private static final int DIALECT_BITS = 0x1FF;
    private static final int PENDING_DIALECT_SHIFT = 22;
    private static final int FILE_BITS = -EXTENDED;

    /** The state for text that is only tags, read as Extended Gherkin whatever its lines start with. */
    public static final int TAG_TEXT_STATE = TAG_TEXT | EXTENDED;

    private static final int INITIAL_QUEUE = 16;

    private final GherkinDialects dialects;
    private final GherkinDialect defaultDialect;
    private final List<GherkinDialect> known;
    private final @Nullable KeywordTable[] tables;

    private TokenKind[] qKind = new TokenKind[INITIAL_QUEUE];
    private int[] qStart = new int[INITIAL_QUEUE];
    private int[] qEnd = new int[INITIAL_QUEUE];
    private int[] qState = new int[INITIAL_QUEUE];
    private int[] qDialect = new int[INITIAL_QUEUE];
    private boolean[] qExtended = new boolean[INITIAL_QUEUE];
    private int qHead;
    private int qTail;

    private CharSequence buffer = "";
    private int end;

    /*
     * The last lookahead of precedesFeature: the lines it went on from, with what it read the tags as and in which
     * state, and its answer. From any of those lines it reads the same lines to the same answer, so a run of tag lines
     * before a pending "# extended:" is read once, not once per line.
     */
    private int[] lookaheadLines = new int[16];
    private int lookaheadCount;
    private boolean lookaheadAnnotations;
    private int lookaheadState;
    private boolean lookaheadAnswer;
    private int next;
    private int nextState;
    private int skipBefore;
    private @Nullable TokenKind curKind;
    private int curStart;
    private int curEnd;
    private int curState;
    private int curDialect;
    private boolean curExtended;

    /**
     * A lexer that starts in English.
     *
     * @param dialects the dialects a {@code # language:} header may name
     */
    public GherkinLexer(GherkinDialects dialects) {
        this(dialects, defaultDialectOf(dialects));
    }

    /**
     * @param dialects       the dialects a {@code # language:} header may name
     * @param defaultDialect the dialect of a text that names none
     */
    public GherkinLexer(GherkinDialects dialects, GherkinDialect defaultDialect) {
        this(dialects, defaultDialect, emptyTables(dialects));
    }

    GherkinLexer(GherkinDialects dialects, GherkinDialect defaultDialect, @Nullable KeywordTable[] tables) {
        this.dialects = Objects.requireNonNull(dialects, "dialects");
        this.defaultDialect = Objects.requireNonNull(defaultDialect, "defaultDialect");
        this.known = dialects.dialects();
        if (known.size() >= DIALECT_BITS) {
            throw new IllegalArgumentException("A lexer knows at most " + (DIALECT_BITS - 1) + " dialects");
        }
        this.tables = tables;
    }

    static GherkinDialect defaultDialectOf(GherkinDialects dialects) {
        return dialects.find("en").orElse(GherkinDialect.ENGLISH);
    }

    static @Nullable KeywordTable[] buildTables(GherkinDialects dialects, GherkinDialect defaultDialect) {
        List<GherkinDialect> known = dialects.dialects();
        @Nullable KeywordTable[] tables = new KeywordTable[known.size() + 1];
        KeywordTable def = new KeywordTable(defaultDialect);
        tables[0] = def;
        for (int i = 0; i < known.size(); i++) {
            GherkinDialect dialect = known.get(i);
            tables[i + 1] = dialect.equals(defaultDialect) ? def : new KeywordTable(dialect);
        }
        return tables;
    }

    private static @Nullable KeywordTable[] emptyTables(GherkinDialects dialects) {
        return new KeywordTable[dialects.dialects().size() + 1];
    }

    /**
     * Starts reading a whole text from {@link #INITIAL_STATE}.
     *
     * @param text Gherkin text
     */
    public void start(CharSequence text) {
        start(text, 0, text.length(), INITIAL_STATE);
    }

    /**
     * Starts reading at {@code start}, which is the start of the text or of a token this lexer produced from it.
     *
     * @param buffer the text
     * @param start  where to start: {@code 0}, or a token's start
     * @param end    where to stop
     * @param state  {@link #INITIAL_STATE}, or the {@link #state()} the token at {@code start} had
     */
    public void start(CharSequence buffer, int start, int end, int state) {
        Objects.checkFromToIndex(start, end, buffer.length());
        this.buffer = buffer;
        this.end = end;
        lookaheadCount = 0;
        int lineStart = start;
        while (lineStart > 0 && !isBreak(buffer.charAt(lineStart - 1))) {
            lineStart--;
        }
        qHead = 0;
        qTail = 0;
        curKind = null;
        next = lineStart;
        nextState = state;
        skipBefore = start;
        advance();
    }

    /**
     * @return the kind of the current token, or {@code null} when the text is read
     */
    public @Nullable TokenKind tokenKind() {
        return curKind;
    }

    /**
     * @return the offset of the current token's first character
     */
    public int tokenStart() {
        requireCurrent();
        return curStart;
    }

    /**
     * @return the offset just after the current token
     */
    public int tokenEnd() {
        requireCurrent();
        return curEnd;
    }

    /**
     * @return the state to restart at the current token with; {@link #INITIAL_STATE} at the start of a line in no
     *         block, in the default dialect and standard Gherkin, with no directive pending
     */
    public int state() {
        requireCurrent();
        return curState;
    }

    /**
     * @return the dialect the current token is read in; on a {@code Feature:} line, the one it starts
     */
    public GherkinDialect dialect() {
        requireCurrent();
        return dialect(curDialect);
    }

    /**
     * @return whether the current token is read as Extended Gherkin: on a tag line, whether its tags take
     *         arguments; on a {@code Feature:} line, whether that feature is extended
     */
    public boolean extended() {
        requireCurrent();
        return curExtended;
    }

    /**
     * Moves to the next token.
     */
    public void advance() {
        while (true) {
            if (qHead == qTail) {
                qHead = 0;
                qTail = 0;
                while (qTail == 0 && next < end) {
                    lexLine();
                }
                if (qTail == 0) {
                    curKind = null;
                    return;
                }
            }
            int index = qHead++;
            int tokEnd = qEnd[index];
            if (tokEnd <= skipBefore) {
                continue;
            }
            int tokStart = qStart[index];
            curKind = qKind[index];
            curStart = Math.max(tokStart, skipBefore);
            curEnd = tokEnd;
            curState = qState[index];
            curDialect = qDialect[index];
            curExtended = qExtended[index];
            return;
        }
    }

    /**
     * Reads a whole text.
     *
     * @param text Gherkin text
     * @return its tokens, in order
     */
    public List<SyntaxToken> tokens(CharSequence text) {
        String source = text.toString();
        List<SyntaxToken> tokens = new ArrayList<>();
        start(source);
        for (TokenKind kind = tokenKind(); kind != null; advance(), kind = tokenKind()) {
            tokens.add(new SyntaxToken(kind, source, tokenStart(), tokenEnd()));
        }
        return tokens;
    }

    private void requireCurrent() {
        if (curKind == null) {
            throw new IllegalStateException("The text is read");
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Lines
    // ------------------------------------------------------------------------------------------------

    /** Reads the line starting at {@code next}, or more for a tag block, and sets the state of the line after. */
    private void lexLine() {
        int state = nextState;
        switch (state & BLOCK) {
            case DOC_STRING -> docStringLine(next, state);
            case TAG_TEXT -> tagRun(next, state, state, true);
            case TAG_BLOCK -> {
                if (quote(state) == 0 && headerAt(next, state)) {
                    line(next, state & FILE_BITS, state);
                } else {
                    tagRun(next, state, state, false);
                }
            }
            default -> line(next, state, state);
        }
    }

    private void line(int start, int state, int tokenState) {
        int lineEnd = lineEnd(start);
        int first = start;
        while (first < lineEnd && isSpace(first)) {
            first++;
        }
        int dialect = dialectField(state);
        boolean extended = (state & EXTENDED) != 0;
        add(TokenKind.WHITESPACE, start, first, tokenState, dialect, extended);
        if (first == lineEnd) {
            newline(lineEnd, tokenState, dialect, extended, state);
            return;
        }
        int last = trimEnd(first, lineEnd);
        char c = buffer.charAt(first);
        int after = state;
        if (c == '#') {
            boolean directive = false;
            String language = Directives.language(buffer, first, last);
            if (language != null) {
                directive = true;
                Optional<GherkinDialect> found = dialects.find(language);
                if (found.isPresent()) {
                    after = (after & ~(DIALECT_BITS << PENDING_DIALECT_SHIFT))
                            | ((field(found.get()) + 1) << PENDING_DIALECT_SHIFT);
                }
            } else {
                String ext = Directives.extended(buffer, first, last);
                if (ext != null) {
                    directive = true;
                    if (ext.equalsIgnoreCase("true") || ext.equalsIgnoreCase("false")) {
                        after = (after & ~(0b11 << PENDING_EXTENDED_SHIFT))
                                | ((ext.equalsIgnoreCase("true") ? 2 : 1) << PENDING_EXTENDED_SHIFT);
                    }
                }
            }
            add(directive ? TokenKind.DIRECTIVE : TokenKind.COMMENT, first, last, tokenState, dialect, extended);
        } else if (c == '@') {
            if (annotations(start, state)) {
                tagRun(first, state & FILE_BITS, tokenState, false);
                return;
            }
            plainTags(first, last, tokenState, dialect);
        } else {
            KeywordTable.Entry header = headerOf(buffer, first, last, state);
            if (header != null) {
                if (header.kind() == TokenKind.FEATURE_KEYWORD) {
                    after = beginFeature(state);
                    dialect = dialectField(after);
                    extended = (after & EXTENDED) != 0;
                }
                int colon = first + header.length();
                add(header.kind(), first, colon, tokenState, dialect, extended);
                add(TokenKind.COLON, colon, colon + 1, tokenState, dialect, extended);
                rest(colon + 1, last, TokenKind.NAME, tokenState, dialect, extended);
            } else if (c == '|') {
                row(first, last, tokenState, dialect, extended);
            } else if (isFence(first, last, '"') || isFence(first, last, '`')) {
                add(TokenKind.DOCSTRING_FENCE, first, first + 3, tokenState, dialect, extended);
                rest(first + 3, last, TokenKind.DOCSTRING_CONTENT_TYPE, tokenState, dialect, extended);
                after = (state & FILE_BITS) | DOC_STRING | (c == '`' ? BACKTICKS : 0);
            } else {
                KeywordTable.Entry step = table(dialect).step(buffer, first, last);
                if (step != null) {
                    int keywordEnd = first + step.length();
                    add(step.kind(), first, keywordEnd, tokenState, dialect, extended);
                    rest(keywordEnd, last, TokenKind.STEP_TEXT, tokenState, dialect, extended);
                } else {
                    add(TokenKind.TEXT, first, last, tokenState, dialect, extended);
                }
            }
        }
        add(TokenKind.WHITESPACE, last, lineEnd, tokenState, dialect, extended);
        newline(lineEnd, tokenState, dialect, extended, after);
    }

    private void docStringLine(int start, int state) {
        int lineEnd = lineEnd(start);
        int dialect = dialectField(state);
        boolean extended = (state & EXTENDED) != 0;
        int first = start;
        while (first < lineEnd && isSpace(first)) {
            first++;
        }
        int last = trimEnd(first, lineEnd);
        char fenceChar = (state & BACKTICKS) != 0 ? '`' : '"';
        if (last - first == 3 && isFence(first, last, fenceChar)) {
            add(TokenKind.WHITESPACE, start, first, state, dialect, extended);
            add(TokenKind.DOCSTRING_FENCE, first, last, state, dialect, extended);
            add(TokenKind.WHITESPACE, last, lineEnd, state, dialect, extended);
            newline(lineEnd, state, dialect, extended, state & FILE_BITS);
        } else {
            add(TokenKind.DOCSTRING_TEXT, start, lineEnd, state, dialect, extended);
            newline(lineEnd, state, dialect, extended, state);
        }
    }

    /** Standard Gherkin tags: whitespace-separated words starting with {@code @}, then an optional comment. */
    private void plainTags(int start, int last, int tokenState, int dialect) {
        int at = start;
        while (at < last) {
            int wordEnd = at;
            while (wordEnd < last && !Character.isWhitespace(buffer.charAt(wordEnd))) {
                wordEnd++;
            }
            if (wordEnd == at) {
                while (wordEnd < last && Character.isWhitespace(buffer.charAt(wordEnd))) {
                    wordEnd++;
                }
                add(TokenKind.WHITESPACE, at, wordEnd, tokenState, dialect, false);
            } else if (buffer.charAt(at) == '#') {
                add(TokenKind.COMMENT, at, last, tokenState, dialect, false);
                wordEnd = last;
            } else {
                boolean tag = buffer.charAt(at) == '@' && wordEnd - at > 1;
                add(tag ? TokenKind.TAG : TokenKind.WORD, at, wordEnd, tokenState, dialect, false);
            }
            at = wordEnd;
        }
    }

    private void row(int start, int last, int tokenState, int dialect, boolean extended) {
        int at = start;
        while (at < last) {
            char c = buffer.charAt(at);
            if (c == '|') {
                add(TokenKind.PIPE, at, at + 1, tokenState, dialect, extended);
                at++;
            } else if (isSpace(at)) {
                int spaceEnd = at;
                while (spaceEnd < last && isSpace(spaceEnd)) {
                    spaceEnd++;
                }
                add(TokenKind.WHITESPACE, at, spaceEnd, tokenState, dialect, extended);
                at = spaceEnd;
            } else {
                int cellEnd = at;
                while (cellEnd < last && buffer.charAt(cellEnd) != '|') {
                    cellEnd += buffer.charAt(cellEnd) == '\\' && cellEnd + 1 < last ? 2 : 1;
                }
                int content = trimEnd(at, cellEnd);
                add(TokenKind.CELL, at, content, tokenState, dialect, extended);
                add(TokenKind.WHITESPACE, content, cellEnd, tokenState, dialect, extended);
                at = cellEnd;
            }
        }
    }

    /** Whitespace, then a token of {@code kind} up to {@code last} if anything is left. */
    private void rest(int from, int last, TokenKind kind, int tokenState, int dialect, boolean extended) {
        int at = from;
        while (at < last && isSpace(at)) {
            at++;
        }
        add(TokenKind.WHITESPACE, from, at, tokenState, dialect, extended);
        add(kind, at, last, tokenState, dialect, extended);
    }

    private void newline(int lineEnd, int tokenState, int dialect, boolean extended, int nextLineState) {
        next = lineAfter(lineEnd);
        add(TokenKind.NEWLINE, lineEnd, next, tokenState, dialect, extended);
        nextState = nextLineState;
    }

    // ------------------------------------------------------------------------------------------------
    // Extended Gherkin tags
    // ------------------------------------------------------------------------------------------------

    /**
     * Reads tag tokens from {@code start} up to the end of the line where the block closes, or the text's end when
     * {@code text} is set. {@code state} holds the open brackets and quote when the block continues from a line
     * before; {@code tokenState} is the state of the line {@code start} is on.
     */
    private void tagRun(int start, int state, int tokenState, boolean text) {
        int file = state & FILE_BITS;
        int dialect = dialectField(state);
        boolean continued = (state & BLOCK) == TAG_BLOCK || (state & BLOCK) == TAG_TEXT;
        int depth = continued ? (state >>> DEPTH_SHIFT) & DEPTH_BITS : 0;
        char quote = continued ? quote(state) : 0;
        int lineState = tokenState;
        int at = start;
        if (quote != 0) {
            int stringEnd = stringEnd(at, quote);
            add(TokenKind.STRING, at, stringEnd, lineState, dialect, true);
            if (crossesLine(at, stringEnd)) {
                lineState = tagState(file, text, depth, quote);
            }
            at = stringEnd;
        }
        while (at < end) {
            char c = buffer.charAt(at);
            int tokenEnd = at + 1;
            TokenKind kind;
            if (isBreak(c)) {
                tokenEnd = lineAfter(at);
                add(TokenKind.NEWLINE, at, tokenEnd, lineState, dialect, true);
                at = tokenEnd;
                lineState = tagState(file, text, depth, (char) 0);
                if (!text && (depth <= 0 || headerAt(at, lineState))) {
                    next = at;
                    nextState = file;
                    return;
                }
                continue;
            }
            if (isSpace(at)) {
                while (tokenEnd < end && isSpace(tokenEnd)) {
                    tokenEnd++;
                }
                kind = TokenKind.WHITESPACE;
            } else if (c == '#') {
                int lineEnd = lineEnd(at);
                tokenEnd = trimEnd(at, lineEnd);
                add(TokenKind.COMMENT, at, tokenEnd, lineState, dialect, true);
                at = tokenEnd;
                kind = TokenKind.WHITESPACE;
                tokenEnd = lineEnd;
            } else if (c == '"' || c == '\'') {
                tokenEnd = stringEnd(at + 1, c);
                add(TokenKind.STRING, at, tokenEnd, lineState, dialect, true);
                if (crossesLine(at, tokenEnd)) {
                    lineState = tagState(file, text, depth, c);
                }
                at = tokenEnd;
                continue;
            } else if (c == '@') {
                tokenEnd = wordEnd(at + 1);
                kind = TokenKind.TAG;
            } else if (Word.isDelimiter(c)) {
                switch (c) {
                    case '(' -> {
                        kind = TokenKind.LPAREN;
                        depth++;
                    }
                    case ')' -> {
                        kind = TokenKind.RPAREN;
                        depth--;
                    }
                    case '[' -> {
                        kind = TokenKind.LBRACKET;
                        depth++;
                    }
                    case ']' -> {
                        kind = TokenKind.RBRACKET;
                        depth--;
                    }
                    case '{' -> {
                        kind = TokenKind.LBRACE;
                        depth++;
                    }
                    case '}' -> {
                        kind = TokenKind.RBRACE;
                        depth--;
                    }
                    case ',' -> kind = TokenKind.COMMA;
                    default -> kind = TokenKind.EQUALS;
                }
            } else {
                tokenEnd = wordEnd(at);
                kind = Word.isNumber(buffer, at, tokenEnd) ? TokenKind.NUMBER : TokenKind.WORD;
            }
            add(kind, at, tokenEnd, lineState, dialect, true);
            at = tokenEnd;
        }
        next = end;
        nextState = text || depth > 0 ? tagState(file, text, depth, (char) 0) : file;
    }

    /** Where a string whose content starts at {@code from} ends: after its closing quote, or the text's end. */
    private int stringEnd(int from, char quote) {
        int at = from;
        while (at < end) {
            char c = buffer.charAt(at);
            if (c == '\\') {
                at += 2;
            } else if (c == quote) {
                return at + 1;
            } else {
                at++;
            }
        }
        return end;
    }

    private int wordEnd(int from) {
        int at = from;
        while (at < end && !Character.isWhitespace(buffer.charAt(at)) && !Word.isDelimiter(buffer.charAt(at))) {
            at++;
        }
        return at;
    }

    /**
     * Whether a tag line starting at {@code start} takes arguments: when it is extended, or when a pending
     * {@code # extended:} changes that and the tags belong to the next feature.
     */
    private boolean annotations(int start, int state) {
        boolean extended = (state & EXTENDED) != 0;
        int pending = (state >>> PENDING_EXTENDED_SHIFT) & 0b11;
        if (pending != 0 && (pending == 2) != extended && precedesFeature(start, pending == 2, state)) {
            return pending == 2;
        }
        return extended;
    }

    /**
     * Whether the tags starting at {@code start}, read as Extended Gherkin or not, are the next feature's: only
     * blank lines, comments and more tags stand between them and a {@code Feature:} line.
     */
    private boolean precedesFeature(int start, boolean annotations, int state) {
        if (lookaheadCount > 0 && annotations == lookaheadAnnotations && state == lookaheadState
                && Arrays.binarySearch(lookaheadLines, 0, lookaheadCount, start) >= 0) {
            return lookaheadAnswer;
        }
        lookaheadCount = 0;
        lookaheadAnnotations = annotations;
        lookaheadState = state;
        lookaheadAnswer = readsToFeature(start, annotations, state);
        return lookaheadAnswer;
    }

    private boolean readsToFeature(int start, boolean annotations, int state) {
        int at = start;
        while (at < end) {
            if (lookaheadCount == lookaheadLines.length) {
                lookaheadLines = Arrays.copyOf(lookaheadLines, lookaheadCount * 2);
            }
            lookaheadLines[lookaheadCount++] = at;
            int lineEnd = lineEnd(at);
            int first = at;
            while (first < lineEnd && isSpace(first)) {
                first++;
            }
            if (first == lineEnd || buffer.charAt(first) == '#') {
                at = lineAfter(lineEnd);
            } else if (buffer.charAt(first) == '@') {
                at = annotations ? endOfTagBlock(at, state) : lineAfter(lineEnd);
                if (at < 0) {
                    return true; // never closed: read them as extended tags, which reports it
                }
            } else {
                int last = trimEnd(first, lineEnd);
                KeywordTable.Entry header = headerOf(buffer, first, last, state);
                return header != null && header.kind() == TokenKind.FEATURE_KEYWORD;
            }
        }
        return false;
    }

    /** The start of the line after the tag block starting at {@code start}, or {@code -1} if it is never closed. */
    private int endOfTagBlock(int start, int state) {
        int depth = 0;
        char quote = 0;
        for (int at = start; at < end; at++) {
            char c = buffer.charAt(at);
            if (quote != 0) {
                if (c == '\\') {
                    at++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                at = lineEnd(at) - 1;
            } else if ("([{".indexOf(c) >= 0) {
                depth++;
            } else if (")]}".indexOf(c) >= 0) {
                depth--;
            } else if (isBreak(c)) {
                int nextLine = lineAfter(at);
                if (depth <= 0 || headerAt(nextLine, state)) {
                    return nextLine;
                }
                at = nextLine - 1;
            }
        }
        return depth <= 0 && quote == 0 ? end : -1;
    }

    private static int tagState(int file, boolean text, int depth, char quote) {
        int quoteBits = quote == '"' ? 1 : quote == '\'' ? 2 : 0;
        return file | (text ? TAG_TEXT : TAG_BLOCK) | (Math.clamp(depth, 0, DEPTH_BITS) << DEPTH_SHIFT)
                | (quoteBits << QUOTE_SHIFT);
    }

    private static char quote(int state) {
        return switch ((state >>> QUOTE_SHIFT) & 0b11) {
            case 1 -> '"';
            case 2 -> '\'';
            default -> 0;
        };
    }

    // ------------------------------------------------------------------------------------------------
    // Dialects and the file header
    // ------------------------------------------------------------------------------------------------

    /** A header line: a Feature keyword of the dialect about to take effect, or any keyword of the current one. */
    private KeywordTable.@Nullable Entry headerOf(CharSequence text, int start, int last, int state) {
        int pending = (state >>> PENDING_DIALECT_SHIFT) & DIALECT_BITS;
        if (pending != 0) {
            KeywordTable.Entry next = table(pending - 1).header(text, start, last);
            if (next != null && next.kind() == TokenKind.FEATURE_KEYWORD) {
                return next;
            }
        }
        return table(dialectField(state)).header(text, start, last);
    }

    private boolean headerAt(int start, int state) {
        int lineEnd = lineEnd(start);
        int first = start;
        while (first < lineEnd && isSpace(first)) {
            first++;
        }
        return first < lineEnd && headerOf(buffer, first, trimEnd(first, lineEnd), state) != null;
    }

    /** Applies the pending directives: a {@code Feature:} line starts. */
    private static int beginFeature(int state) {
        int result = state;
        int pendingDialect = (state >>> PENDING_DIALECT_SHIFT) & DIALECT_BITS;
        if (pendingDialect != 0) {
            result = (result & ~(DIALECT_BITS << DIALECT_SHIFT)) | ((pendingDialect - 1) << DIALECT_SHIFT);
        }
        int pendingExtended = (state >>> PENDING_EXTENDED_SHIFT) & 0b11;
        if (pendingExtended != 0) {
            result = pendingExtended == 2 ? result | EXTENDED : result & ~EXTENDED;
        }
        return result & ~(DIALECT_BITS << PENDING_DIALECT_SHIFT) & ~(0b11 << PENDING_EXTENDED_SHIFT);
    }

    private KeywordTable table(int field) {
        KeywordTable table = tables[field];
        if (table == null) {
            table = new KeywordTable(dialect(field));
            tables[field] = table;
        }
        return table;
    }

    private int field(GherkinDialect dialect) {
        return dialect.equals(defaultDialect) ? 0 : known.indexOf(dialect) + 1;
    }

    private GherkinDialect dialect(int field) {
        return field == 0 ? defaultDialect : known.get(field - 1);
    }

    private static int dialectField(int state) {
        return (state >>> DIALECT_SHIFT) & DIALECT_BITS;
    }

    // ------------------------------------------------------------------------------------------------
    // Characters
    // ------------------------------------------------------------------------------------------------

    private void add(TokenKind kind, int start, int tokenEnd, int state, int dialect, boolean extended) {
        if (tokenEnd > start) {
            if (qTail == qKind.length) {
                growQueue();
            }
            int i = qTail++;
            qKind[i] = kind;
            qStart[i] = start;
            qEnd[i] = tokenEnd;
            qState[i] = state;
            qDialect[i] = dialect;
            qExtended[i] = extended;
        }
    }

    private void growQueue() {
        int newCap = qKind.length * 2;
        TokenKind[] nKind = new TokenKind[newCap];
        System.arraycopy(qKind, 0, nKind, 0, qTail);
        qKind = nKind;
        qStart = Arrays.copyOf(qStart, newCap);
        qEnd = Arrays.copyOf(qEnd, newCap);
        qState = Arrays.copyOf(qState, newCap);
        qDialect = Arrays.copyOf(qDialect, newCap);
        qExtended = Arrays.copyOf(qExtended, newCap);
    }

    private boolean isFence(int first, int last, char q) {
        return last - first >= 3 && buffer.charAt(first) == q && buffer.charAt(first + 1) == q
                && buffer.charAt(first + 2) == q;
    }

    /** Whitespace other than a line break; a byte order mark at the start of the text counts. */
    private boolean isSpace(int at) {
        char c = buffer.charAt(at);
        return c == ' ' || c == '\t' || (Character.isWhitespace(c) && !isBreak(c)) || (at == 0 && c == '\uFEFF');
    }

    private int lineEnd(int from) {
        int at = from;
        while (at < end && !isBreak(buffer.charAt(at))) {
            at++;
        }
        return at;
    }

    /** The start of the line after the line break at {@code lineEnd}, or the end of the text. */
    private int lineAfter(int lineEnd) {
        if (lineEnd >= end) {
            return end;
        }
        return buffer.charAt(lineEnd) == '\r' && lineEnd + 1 < end && buffer.charAt(lineEnd + 1) == '\n'
                ? lineEnd + 2 : lineEnd + 1;
    }

    private int trimEnd(int start, int last) {
        int at = last;
        while (at > start) {
            char c = buffer.charAt(at - 1);
            if (c != ' ' && c != '\t' && !Character.isWhitespace(c)) {
                break;
            }
            at--;
        }
        return at;
    }

    private boolean crossesLine(int start, int tokenEnd) {
        for (int at = start; at < tokenEnd; at++) {
            if (isBreak(buffer.charAt(at))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBreak(char c) {
        return c == '\n' || c == '\r';
    }
}
