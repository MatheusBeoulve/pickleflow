package io.pickleflow.processor;

import com.palantir.javapoet.CodeBlock;
import io.pickleflow.gherkin.api.query.QueryExpression;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compiles boolean {@code @Where} tag expressions into direct {@link QueryExpression} builder code blocks at compile
 * time, falling back to {@link QueryExpression#text(String)} only for attribute, selector, or text predicates.
 */
final class WhereCompiler {

    private enum TokenType { TAG, ALL, AND, OR, NOT, LPAREN, RPAREN }

    private record Token(TokenType type, String text) {}

    private WhereCompiler() {}

    static @Nullable CodeBlock compile(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String trimmed = query.trim();
        if ("*".equals(trimmed)) {
            return null;
        }
        List<Token> tokens = tokenizeBooleanTags(trimmed);
        if (tokens == null || tokens.isEmpty()) {
            return CodeBlock.of("$T.text($S)", QueryExpression.class, trimmed);
        }
        Parser parser = new Parser(tokens);
        @Nullable CodeBlock compiled = parser.parse();
        return compiled != null ? compiled : CodeBlock.of("$T.text($S)", QueryExpression.class, trimmed);
    }

    private static @Nullable List<Token> tokenizeBooleanTags(String query) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        int len = query.length();
        while (i < len) {
            char c = query.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '(') {
                tokens.add(new Token(TokenType.LPAREN, "("));
                i++;
                continue;
            }
            if (c == ')') {
                tokens.add(new Token(TokenType.RPAREN, ")"));
                i++;
                continue;
            }
            if (c == '*') {
                tokens.add(new Token(TokenType.ALL, "*"));
                i++;
                continue;
            }
            if (c == '!') {
                if (i + 1 < len && query.charAt(i + 1) == '=') {
                    return null;
                }
                tokens.add(new Token(TokenType.NOT, "!"));
                i++;
                continue;
            }
            if (c == '&' && i + 1 < len && query.charAt(i + 1) == '&') {
                tokens.add(new Token(TokenType.AND, "&&"));
                i += 2;
                continue;
            }
            if (c == '|' && i + 1 < len && query.charAt(i + 1) == '|') {
                tokens.add(new Token(TokenType.OR, "||"));
                i += 2;
                continue;
            }
            if (c == '@') {
                int start = i + 1;
                int end = start;
                while (end < len && isTagChar(query.charAt(end))) {
                    end++;
                }
                if (end == start) {
                    return null;
                }
                // Any '(' or comparison operator attached to a tag means an attribute/value query
                int after = end;
                while (after < len && Character.isWhitespace(query.charAt(after))) {
                    after++;
                }
                if (after < len) {
                    char next = query.charAt(after);
                    if (next == '('
                            || next == '=' || next == '>' || next == '<' || next == '~'
                            || (next == '!' && after + 1 < len && query.charAt(after + 1) == '=')) {
                        return null;
                    }
                }
                tokens.add(new Token(TokenType.TAG, query.substring(start, end)));
                i = end;
                continue;
            }
            if (Character.isLetter(c)) {
                int start = i;
                while (i < len && Character.isLetter(query.charAt(i))) {
                    i++;
                }
                String word = query.substring(start, i).toUpperCase(Locale.ROOT);
                switch (word) {
                    case "AND" -> tokens.add(new Token(TokenType.AND, word));
                    case "OR" -> tokens.add(new Token(TokenType.OR, word));
                    case "NOT" -> tokens.add(new Token(TokenType.NOT, word));
                    default -> {
                        return null;
                    }
                }
                continue;
            }
            return null;
        }
        return tokens;
    }

    private static boolean isTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    private static final class Parser {
        private final List<Token> tokens;
        private int index;

        private Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        @Nullable CodeBlock parse() {
            CodeBlock expr = parseOr();
            if (expr == null || index < tokens.size()) {
                return null;
            }
            return expr;
        }

        private @Nullable CodeBlock parseOr() {
            CodeBlock left = parseAnd();
            if (left == null) {
                return null;
            }
            while (accept(TokenType.OR)) {
                CodeBlock right = parseAnd();
                if (right == null) {
                    return null;
                }
                left = CodeBlock.of("$L.or($L)", left, right);
            }
            return left;
        }

        private @Nullable CodeBlock parseAnd() {
            CodeBlock left = parseUnary();
            if (left == null) {
                return null;
            }
            while (true) {
                if (accept(TokenType.AND) || startsTerm(peek())) {
                    CodeBlock right = parseUnary();
                    if (right == null) {
                        return null;
                    }
                    left = CodeBlock.of("$L.and($L)", left, right);
                } else {
                    return left;
                }
            }
        }

        private @Nullable CodeBlock parseUnary() {
            if (accept(TokenType.NOT)) {
                CodeBlock inner = parseUnary();
                return inner == null ? null : CodeBlock.of("$T.not($L)", QueryExpression.class, inner);
            }
            return parsePrimary();
        }

        private @Nullable CodeBlock parsePrimary() {
            Token token = peek();
            if (token == null) {
                return null;
            }
            return switch (token.type()) {
                case LPAREN -> {
                    index++;
                    CodeBlock grouped = parseOr();
                    if (grouped == null || !accept(TokenType.RPAREN)) {
                        yield null;
                    }
                    yield grouped;
                }
                case TAG -> {
                    index++;
                    yield CodeBlock.of("$T.tag($S)", QueryExpression.class, token.text());
                }
                case ALL -> {
                    index++;
                    yield CodeBlock.of("$T.all()", QueryExpression.class);
                }
                default -> null;
            };
        }

        private @Nullable Token peek() {
            return index < tokens.size() ? tokens.get(index) : null;
        }

        private boolean accept(TokenType type) {
            if (index < tokens.size() && tokens.get(index).type() == type) {
                index++;
                return true;
            }
            return false;
        }

        private static boolean startsTerm(@Nullable Token token) {
            if (token == null) {
                return false;
            }
            return switch (token.type()) {
                case TAG, ALL, NOT, LPAREN -> true;
                default -> false;
            };
        }
    }
}
