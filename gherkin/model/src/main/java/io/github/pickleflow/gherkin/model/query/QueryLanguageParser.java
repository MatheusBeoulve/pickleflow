package io.github.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.PatternSyntaxException;

/**
 * Recursive-descent parser of the PickleFlow Query Language.
 *
 * <pre>
 * query      := or
 * or         := and (("or" | "||") and)*
 * and        := unary (("and" | "&amp;&amp;")? unary)*          adjacent terms are ANDed
 * unary      := ("not" | "!") unary | primary
 * primary    := "(" or ")" | tag | selector | text
 * tag        := "@" name [ "(" [tagOr] ")" | operator (value | objBlock) ]
 * tagOr      := tagAnd (("or" | "||") tagAnd)*           (cannot mix "," and "or" at the same level)
 * tagAnd     := tagUnary (("," | "and" | "&amp;&amp;") tagUnary)*
 * tagUnary   := ("not" | "!") tagUnary | tagPrimary
 * tagPrimary := "(" tagOr ")" | tagTerm
 * tagTerm    := [attrPath] operator value | [attrPath "="] objBlock | value
 * objBlock   := "{" [objOr] "}"
 * objOr      := objAnd (("or" | "||") objAnd)*           (cannot mix "," and "or" at the same level)
 * objAnd     := objUnary (("," | "and" | "&amp;&amp;") objUnary)*
 * objUnary   := ("not" | "!") objUnary | objPrimary
 * objPrimary := "(" objOr ")" | tagTerm
 * selector   := ("feature" | "scenario" | "rule" | "step" | "file" | "is") ":" value
 * text       := word | string
 * operator   := "=" | "!=" | "&gt;" | "&gt;=" | "&lt;" | "&lt;=" | "~="
 * </pre>
 *
 * <p>Keywords and selectors ignore case. Strings are quoted with {@code "} or {@code '}, with {@code \} escaping
 * the next character; values containing spaces, parentheses, braces, {@code :}, {@code ,} or operator characters must
 * be quoted. Tag terms become {@link TagQueryExpression}s, inside <code>@Name(...)</code> comma acts as shorthand for
 * {@code and}, inside <code>{ ... }</code> expressions match a single object (or any object in a collection), and
 * {@code @Name(value)} compares the value for equality. Malformed text is rejected with a
 * {@link QuerySyntaxException}.</p>
 *
 * @since 0.1.0
 */
public final class QueryLanguageParser {

    /**
     * How deep parentheses, {@code not}s and object blocks may nest, so no query overflows the stack: deeper is a
     * {@link QuerySyntaxException}.
     */
    public static final int MAX_DEPTH = 100;

    private enum Type { TAG, WORD, STRING, OPERATOR, COLON, COMMA, LPAREN, RPAREN, LBRACE, RBRACE, AND, OR, NOT }

    private record Token(Type type, String text, int position) {}

    private record AndResult<T>(T value, int commaPosition) {}

    private record TagExpr(QueryExpression expr, boolean matchesWithoutTag) {}

    private final String query;
    private final List<Token> tokens;
    private int index;
    private int depth;

    private QueryLanguageParser(String query) {
        this.query = query;
        this.tokens = tokenize(query);
    }

    /**
     * Parses Query Language text.
     *
     * @param query query text
     * @return the expression; one matching every target ({@code *}) for null or blank text
     * @throws QuerySyntaxException if the text is malformed
     */
    public static QueryExpression parse(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return MatchAll.INSTANCE;
        }
        QueryLanguageParser parser = new QueryLanguageParser(query);
        QueryExpression expression = parser.parseOr();
        if (parser.index < parser.tokens.size()) {
            Token unexpected = parser.current();
            throw parser.error("Unexpected '" + unexpected.text() + "'", unexpected.position());
        }
        return expression;
    }

    // ── Grammar ─────────────────────────────────────────────────────────────

    private QueryExpression parseOr() {
        QueryExpression left = parseAnd();
        while (accept(Type.OR)) {
            left = QueryExpressions.or(left, parseAnd());
        }
        return left;
    }

    private QueryExpression parseAnd() {
        QueryExpression left = parseUnary();
        while (true) {
            if (accept(Type.AND) || startsTerm(peek())) {
                left = QueryExpressions.and(left, parseUnary());
            } else {
                return left;
            }
        }
    }

    private QueryExpression parseUnary() {
        enter();
        try {
            if (accept(Type.NOT)) {
                return QueryExpressions.not(parseUnary());
            }
            return parsePrimary();
        } finally {
            depth--;
        }
    }

    private QueryExpression parsePrimary() {
        Token token = peek();
        if (token == null) {
            throw error("Expected a term", query.length());
        }
        return switch (token.type()) {
            case LPAREN -> {
                index++;
                QueryExpression grouped = parseOr();
                expect(Type.RPAREN, "Expected ')' to close the '(' at position " + token.position());
                yield grouped;
            }
            case TAG -> {
                index++;
                yield parseTag(token);
            }
            case WORD -> {
                Token next = lookahead(1);
                if (next != null && next.type() == Type.COLON) {
                    index += 2;
                    yield parseSelector(token);
                }
                index++;
                yield "*".equals(token.text())
                        ? MatchAll.INSTANCE
                        : new TextQueryExpression(NamePattern.of(token.text()));
            }
            case STRING -> {
                index++;
                yield new TextQueryExpression(NamePattern.of(token.text()));
            }
            default -> throw error("Unexpected '" + token.text() + "'", token.position());
        };
    }

    private QueryExpression parseTag(Token tag) {
        String name = tag.text();
        if (accept(Type.LPAREN)) {
            if (accept(Type.RPAREN)) {
                return TagQueryExpression.present(name);
            }
            TagExpr body = parseTagOr(name);
            expect(Type.RPAREN, "Expected ')' to close the arguments of @" + name);
            return body.matchesWithoutTag()
                    ? QueryExpressions.and(TagQueryExpression.present(name), body.expr())
                    : body.expr();
        }
        if (peekIs(Type.OPERATOR)) {
            Token opToken = current();
            TagOperator operator = parseOperator();
            if (peekIs(Type.LBRACE)) {
                requireEqualsForObject(operator, opToken);
                return TagQueryExpression.object(name, parseObjectBlock());
            }
            Token value = parseValue();
            return tagExpression(name, null, operator, value);
        }
        return TagQueryExpression.present(name);
    }

    private TagExpr parseTagOr(String name) {
        AndResult<TagExpr> first = parseTagAnd(name);
        TagExpr left = first.value();
        int firstComma = first.commaPosition();
        while (peekIs(Type.OR)) {
            Token orToken = current();
            if (firstComma >= 0) {
                throw error("Cannot mix ',' and '" + orToken.text() + "' without parentheses", orToken.position());
            }
            index++;
            AndResult<TagExpr> right = parseTagAnd(name);
            if (right.commaPosition() >= 0) {
                throw error("Cannot mix ',' and '" + orToken.text() + "' without parentheses", right.commaPosition());
            }
            left = new TagExpr(
                    QueryExpressions.or(left.expr(), right.value().expr()),
                    left.matchesWithoutTag() || right.value().matchesWithoutTag());
        }
        return left;
    }

    private AndResult<TagExpr> parseTagAnd(String name) {
        TagExpr left = parseTagUnary(name);
        int commaPosition = -1;
        while (peekIs(Type.COMMA) || peekIs(Type.AND)) {
            if (peekIs(Type.COMMA)) {
                if (commaPosition < 0) {
                    commaPosition = current().position();
                }
                index++;
            } else {
                index++;
            }
            TagExpr right = parseTagUnary(name);
            left = new TagExpr(
                    QueryExpressions.and(left.expr(), right.expr()),
                    left.matchesWithoutTag() && right.matchesWithoutTag());
        }
        return new AndResult<>(left, commaPosition);
    }

    private TagExpr parseTagUnary(String name) {
        enter();
        try {
            if (isUnaryNot()) {
                index++;
                TagExpr inner = parseTagUnary(name);
                return new TagExpr(QueryExpressions.not(inner.expr()), !inner.matchesWithoutTag());
            }
            return parseTagPrimary(name);
        } finally {
            depth--;
        }
    }

    private TagExpr parseTagPrimary(String name) {
        Token first = peek();
        if (first == null) {
            throw error("Expected a value", query.length());
        }
        if (first.type() == Type.LPAREN) {
            index++;
            TagExpr grouped = parseTagOr(name);
            expect(Type.RPAREN, "Expected ')' to close the '(' at position " + first.position());
            return grouped;
        }
        if (first.type() == Type.LBRACE) {
            return new TagExpr(TagQueryExpression.object(name, parseObjectBlock()), false);
        }
        if (isWordOrKeyword(first) && lookaheadIs(1, Type.OPERATOR)) {
            validateAttributePath(first);
            index++;
            Token opToken = current();
            TagOperator operator = parseOperator();
            if (peekIs(Type.LBRACE)) {
                requireEqualsForObject(operator, opToken);
                return new TagExpr(TagQueryExpression.object(name, first.text(), parseObjectBlock()), false);
            }
            return new TagExpr(tagExpression(name, first.text(), operator, parseValue()), false);
        }
        if (peekIs(Type.OPERATOR)) {
            Token opToken = current();
            TagOperator operator = parseOperator();
            if (peekIs(Type.LBRACE)) {
                requireEqualsForObject(operator, opToken);
                return new TagExpr(TagQueryExpression.object(name, parseObjectBlock()), false);
            }
            return new TagExpr(tagExpression(name, null, operator, parseValue()), false);
        }
        return new TagExpr(tagExpression(name, null, TagOperator.EQUALS, parseValue()), false);
    }

    private TagObjectFilter parseObjectBlock() {
        Token open = current();
        index++;
        if (accept(Type.RBRACE)) {
            return TagObjectFilter.any();
        }
        TagObjectFilter filter = parseObjOr();
        expect(Type.RBRACE, "Expected '}' to close the '{' at position " + open.position());
        return filter;
    }

    private TagObjectFilter parseObjOr() {
        AndResult<TagObjectFilter> first = parseObjAnd();
        TagObjectFilter left = first.value();
        int firstComma = first.commaPosition();
        while (peekIs(Type.OR)) {
            Token orToken = current();
            if (firstComma >= 0) {
                throw error("Cannot mix ',' and '" + orToken.text() + "' without parentheses", orToken.position());
            }
            index++;
            AndResult<TagObjectFilter> right = parseObjAnd();
            if (right.commaPosition() >= 0) {
                throw error("Cannot mix ',' and '" + orToken.text() + "' without parentheses", right.commaPosition());
            }
            left = left.or(right.value());
        }
        return left;
    }

    private AndResult<TagObjectFilter> parseObjAnd() {
        TagObjectFilter left = parseObjUnary();
        int commaPosition = -1;
        while (peekIs(Type.COMMA) || peekIs(Type.AND)) {
            if (peekIs(Type.COMMA)) {
                if (commaPosition < 0) {
                    commaPosition = current().position();
                }
                index++;
            } else {
                index++;
            }
            left = left.and(parseObjUnary());
        }
        return new AndResult<>(left, commaPosition);
    }

    private TagObjectFilter parseObjUnary() {
        enter();
        try {
            if (isUnaryNot()) {
                index++;
                return parseObjUnary().not();
            }
            return parseObjPrimary();
        } finally {
            depth--;
        }
    }

    /** Goes one level deeper, every way of nesting passing through a unary term; refuses past {@link #MAX_DEPTH}. */
    private void enter() {
        if (++depth > MAX_DEPTH) {
            Token token = peek();
            throw error("The query nests more than " + MAX_DEPTH + " levels deep",
                    token == null ? query.length() : token.position());
        }
    }

    private TagObjectFilter parseObjPrimary() {
        Token first = peek();
        if (first == null) {
            throw error("Expected a value", query.length());
        }
        if (first.type() == Type.LPAREN) {
            index++;
            TagObjectFilter grouped = parseObjOr();
            expect(Type.RPAREN, "Expected ')' to close the '(' at position " + first.position());
            return grouped;
        }
        if (first.type() == Type.LBRACE) {
            return TagObjectFilter.object(parseObjectBlock());
        }
        if (isWordOrKeyword(first) && lookaheadIs(1, Type.OPERATOR)) {
            validateAttributePath(first);
            index++;
            Token opToken = current();
            TagOperator operator = parseOperator();
            if (peekIs(Type.LBRACE)) {
                requireEqualsForObject(operator, opToken);
                return TagObjectFilter.object(first.text(), parseObjectBlock());
            }
            return objectComparison(first.text(), operator, parseValue());
        }
        if (peekIs(Type.OPERATOR)) {
            Token opToken = current();
            TagOperator operator = parseOperator();
            if (peekIs(Type.LBRACE)) {
                requireEqualsForObject(operator, opToken);
                return TagObjectFilter.object(parseObjectBlock());
            }
            return objectComparison(null, operator, parseValue());
        }
        return objectComparison(null, TagOperator.EQUALS, parseValue());
    }

    private boolean isUnaryNot() {
        return peekIs(Type.NOT) && !(isWordOrKeyword(peek()) && lookaheadIs(1, Type.OPERATOR));
    }

    private void requireEqualsForObject(TagOperator operator, Token opToken) {
        if (operator != TagOperator.EQUALS) {
            throw error("Object filter '{...}' only supports '='", opToken.position());
        }
    }

    private void validateAttributePath(Token attribute) {
        String path = attribute.text();
        if (path.isEmpty() || path.charAt(0) == '.' || path.charAt(path.length() - 1) == '.' || path.contains("..")) {
            throw error("Invalid attribute path '" + path + "'", attribute.position());
        }
    }

    private TagObjectFilter objectComparison(@Nullable String attribute, TagOperator operator, Token value) {
        try {
            return attribute == null
                    ? TagObjectFilter.value(operator, value.text())
                    : TagObjectFilter.attribute(attribute, operator, value.text());
        } catch (PatternSyntaxException e) {
            throw error("Invalid regular expression '" + value.text() + "': " + e.getDescription(), value.position());
        }
    }

    private QueryExpression tagExpression(String name, @Nullable String attribute, TagOperator operator, Token value) {
        try {
            return attribute == null
                    ? TagQueryExpression.value(name, operator, value.text())
                    : TagQueryExpression.attribute(name, attribute, operator, value.text());
        } catch (PatternSyntaxException e) {
            throw error("Invalid regular expression '" + value.text() + "': " + e.getDescription(), value.position());
        }
    }

    private TagOperator parseOperator() {
        Token token = current();
        index++;
        return TagOperator.fromSymbol(token.text())
                .orElseThrow(() -> error("Unknown operator '" + token.text() + "'", token.position()));
    }

    private QueryExpression parseSelector(Token key) {
        Token value = parseSelectorValue();
        String text = value.text().trim();
        if (text.isEmpty()) {
            throw error("Expected a value after '" + key.text() + ":'", value.position());
        }
        NamePattern pattern = NamePattern.of(text);
        return switch (key.text().toLowerCase(Locale.ROOT)) {
            case "feature" -> new FeatureQueryExpression(pattern);
            case "scenario" -> new ScenarioQueryExpression(pattern);
            case "rule" -> new RuleQueryExpression(pattern);
            case "step" -> new StepQueryExpression(pattern);
            case "file" -> new FileQueryExpression(pattern);
            case "is" -> new KindQueryExpression(KindQueryExpression.Kind.fromKeyword(text)
                    .orElseThrow(() -> error("Unknown kind 'is:" + text + "'; expected is:outline or is:scenario",
                            value.position())));
            default -> throw error("Unknown selector '" + key.text()
                    + ":'; expected feature:, scenario:, rule:, step:, file: or is: (quote text containing ':')",
                    key.position());
        };
    }

    private Token parseSelectorValue() {
        Token token = peek();
        if (token == null || (!isWordOrKeyword(token) && token.type() != Type.STRING)) {
            throw error("Expected a value", token == null ? query.length() : token.position());
        }
        index++;
        return token;
    }

    private static boolean isWordOrKeyword(@Nullable Token token) {
        return token != null && (token.type() == Type.WORD
                || ((token.type() == Type.AND || token.type() == Type.OR || token.type() == Type.NOT)
                    && !token.text().isEmpty() && Character.isLetter(token.text().charAt(0))));
    }

    private Token parseValue() {
        Token token = peek();
        if (token == null || (!isWordOrKeyword(token) && token.type() != Type.STRING)) {
            throw error("Expected a value", token == null ? query.length() : token.position());
        }
        index++;
        return token;
    }

    // ── Token stream ────────────────────────────────────────────────────────

    private static boolean startsTerm(@Nullable Token token) {
        return token != null && switch (token.type()) {
            case TAG, WORD, STRING, LPAREN, NOT -> true;
            default -> false;
        };
    }

    /** The next token, which the caller knows is there. */
    private Token current() {
        Token token = peek();
        if (token == null) {
            throw new IllegalStateException("No token is left at position " + query.length());
        }
        return token;
    }

    private @Nullable Token peek() {
        return index < tokens.size() ? tokens.get(index) : null;
    }

    private @Nullable Token lookahead(int offset) {
        int i = index + offset;
        return i < tokens.size() ? tokens.get(i) : null;
    }

    private boolean peekIs(Type type) {
        Token token = peek();
        return token != null && token.type() == type;
    }

    private boolean lookaheadIs(int offset, Type type) {
        Token token = lookahead(offset);
        return token != null && token.type() == type;
    }

    private boolean accept(Type type) {
        if (peekIs(type)) {
            index++;
            return true;
        }
        return false;
    }

    private void expect(Type type, String message) {
        if (!accept(type)) {
            Token token = peek();
            throw error(message, token == null ? query.length() : token.position());
        }
    }

    private QuerySyntaxException error(String message, int position) {
        return new QuerySyntaxException(message, query, position);
    }

    // ── Tokenizer ───────────────────────────────────────────────────────────

    private List<Token> tokenize(String s) {
        List<Token> list = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(' || c == ')' || c == '{' || c == '}' || c == ':' || c == ',') {
                Type type = switch (c) {
                    case '(' -> Type.LPAREN;
                    case ')' -> Type.RPAREN;
                    case '{' -> Type.LBRACE;
                    case '}' -> Type.RBRACE;
                    case ':' -> Type.COLON;
                    default -> Type.COMMA;
                };
                list.add(new Token(type, String.valueOf(c), i++));
            } else if (c == '&' && next == '&') {
                list.add(new Token(Type.AND, "&&", i));
                i += 2;
            } else if (c == '|' && next == '|') {
                list.add(new Token(Type.OR, "||", i));
                i += 2;
            } else if (c == '!' && next != '=') {
                list.add(new Token(Type.NOT, "!", i++));
            } else if (QueryText.operatorLength(s, i) > 0) {
                int length = QueryText.operatorLength(s, i);
                list.add(new Token(Type.OPERATOR, s.substring(i, i + length), i));
                i += length;
            } else if (c == '"' || c == '\'') {
                int start = i++;
                StringBuilder text = new StringBuilder();
                while (i < s.length() && s.charAt(i) != c) {
                    if (s.charAt(i) == '\\' && i + 1 < s.length()) {
                        i++;
                    }
                    text.append(s.charAt(i++));
                }
                if (i >= s.length()) {
                    throw error("Unterminated string", start);
                }
                i++;
                list.add(new Token(Type.STRING, text.toString(), start));
            } else if (c == '@') {
                int start = i++;
                while (i < s.length() && QueryText.isTagChar(s.charAt(i))) {
                    i++;
                }
                if (i == start + 1) {
                    throw error("Expected a tag name after '@'", start);
                }
                list.add(new Token(Type.TAG, s.substring(start + 1, i), start));
            } else {
                int start = i;
                while (i < s.length() && !QueryText.endsWord(s, i)) {
                    i++;
                }
                String word = s.substring(start, i);
                switch (word.toLowerCase(Locale.ROOT)) {
                    case "and" -> list.add(new Token(Type.AND, word, start));
                    case "or" -> list.add(new Token(Type.OR, word, start));
                    case "not" -> list.add(new Token(Type.NOT, word, start));
                    default -> list.add(new Token(Type.WORD, word, start));
                }
            }
        }
        return list;
    }
}
