package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.syntax.Completions.Item;
import io.pickleflow.gherkin.syntax.Completions.Kind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Completions inside placeholders and expressions: the variables they may name. */
final class ValueCompletions {

    private ValueCompletions() {}

    static List<Item> completeValueExpression(GherkinLanguage language, SyntaxTree tree, String text,
                                                      int lineStart, int lineEnd, int cursor) {
        if (cursor > lineStart) {
            SyntaxToken token = tree.tokenAt(cursor - 1);
            if (token != null && (token.kind() == TokenKind.COMMENT || token.kind() == TokenKind.DIRECTIVE)) {
                return List.of();
            }
        }
        ValueSyntax syntax = language.valueSyntax();
        ValueSyntax.Delimiters p = syntax.placeholder();
        ValueSyntax.Delimiters e = syntax.expression();
        if (p == null && e == null) {
            return List.of();
        }
        String defSep = syntax.placeholderDefault();

        // Small explicit stack avoids heap churn on 3,000-round RobustnessTest runs
        int capacity = 8;
        boolean[] frameIsExpr = new boolean[capacity];
        int[] frameOpen = new int[capacity];
        boolean[] frameDefault = new boolean[capacity];
        int[] frameBraces = new int[capacity];
        char[] frameQuote = new char[capacity];
        int top = -1;

        int pos = lineStart;
        while (pos < cursor) {
            if (top >= 0 && frameIsExpr[top]) {
                char q = frameQuote[top];
                char c = text.charAt(pos);
                if (q != 0) {
                    if (c == '\\' && pos + 1 < cursor) {
                        pos += 2;
                        continue;
                    }
                    if (c == q) {
                        frameQuote[top] = 0;
                    }
                    pos++;
                    continue;
                }
                if (c == '\'' || c == '"') {
                    frameQuote[top] = c;
                    pos++;
                    continue;
                }
                if (e != null && frameBraces[top] == 0
                        && pos + e.close().length() <= cursor && text.regionMatches(pos, e.close(), 0, e.close().length())) {
                    pos += e.close().length();
                    top--;
                    continue;
                }
                if (c == '{') {
                    frameBraces[top]++;
                } else if (c == '}' && frameBraces[top] > 0) {
                    frameBraces[top]--;
                }
                pos++;
                continue;
            }

            if (top >= 0 && !frameIsExpr[top] && p != null
                    && pos + p.close().length() <= cursor && text.regionMatches(pos, p.close(), 0, p.close().length())) {
                pos += p.close().length();
                top--;
                continue;
            }
            if (p != null && pos + p.open().length() <= cursor
                    && text.regionMatches(pos, p.open(), 0, p.open().length())) {
                top++;
                if (top == frameIsExpr.length) {
                    frameIsExpr = grow(frameIsExpr);
                    frameOpen = grow(frameOpen);
                    frameDefault = grow(frameDefault);
                    frameBraces = grow(frameBraces);
                    frameQuote = grow(frameQuote);
                }
                frameIsExpr[top] = false;
                frameOpen[top] = pos;
                frameDefault[top] = false;
                frameBraces[top] = 0;
                frameQuote[top] = 0;
                pos += p.open().length();
                continue;
            }
            if (e != null && pos + e.open().length() <= cursor
                    && text.regionMatches(pos, e.open(), 0, e.open().length())) {
                top++;
                if (top == frameIsExpr.length) {
                    frameIsExpr = grow(frameIsExpr);
                    frameOpen = grow(frameOpen);
                    frameDefault = grow(frameDefault);
                    frameBraces = grow(frameBraces);
                    frameQuote = grow(frameQuote);
                }
                frameIsExpr[top] = true;
                frameOpen[top] = pos;
                frameDefault[top] = false;
                frameBraces[top] = 0;
                frameQuote[top] = 0;
                pos += e.open().length();
                continue;
            }
            if (top >= 0 && !frameIsExpr[top] && !frameDefault[top] && p != null
                    && pos + defSep.length() <= cursor && text.regionMatches(pos, defSep, 0, defSep.length())) {
                frameDefault[top] = true;
                pos += defSep.length();
                continue;
            }
            pos++;
        }

        if (top < 0) {
            return List.of();
        }
        if (!frameIsExpr[top] && !frameDefault[top] && p != null) {
            int openPos = frameOpen[top];
            String typed = text.substring(openPos + p.open().length(), cursor);
            String lower = typed.toLowerCase(Locale.ROOT);
            int replaceEnd = cursor;
            while (replaceEnd < lineEnd && isVarChar(text.charAt(replaceEnd))) {
                replaceEnd++;
            }
            if (replaceEnd + p.close().length() <= lineEnd
                    && text.regionMatches(replaceEnd, p.close(), 0, p.close().length())) {
                replaceEnd += p.close().length();
            } else {
                replaceEnd = cursor;
            }
            List<Item> items = new ArrayList<>();
            for (GherkinLanguage.KnownVariable var : language.variables()) {
                if (lower.isEmpty() || var.name().toLowerCase(Locale.ROOT).startsWith(lower)) {
                    String full = p.open() + var.name() + p.close();
                    items.add(new Item(
                            Kind.VARIABLE,
                            full,
                            full,
                            var.builtIn() ? "Built-in variable" : "Project variable",
                            var.description(),
                            false,
                            openPos,
                            replaceEnd));
                }
            }
            return items;
        }
        if (frameIsExpr[top] && frameQuote[top] == 0 && e != null) {
            int bodyStart = frameOpen[top] + e.open().length();
            int wordStart = cursor;
            while (wordStart > bodyStart && isVarChar(text.charAt(wordStart - 1))) {
                wordStart--;
            }
            boolean hasHash = wordStart > bodyStart && text.charAt(wordStart - 1) == '#';
            int replaceStart = hasHash ? wordStart - 1 : wordStart;
            if (replaceStart > bodyStart && !isExpressionVarBoundary(text.charAt(replaceStart - 1))) {
                return List.of();
            }
            String prefix = text.substring(wordStart, cursor).toLowerCase(Locale.ROOT);
            List<Item> items = new ArrayList<>();
            for (GherkinLanguage.KnownVariable var : language.variables()) {
                if (prefix.isEmpty() || var.name().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    String label = "#" + var.name();
                    items.add(new Item(
                            Kind.VARIABLE,
                            label,
                            label,
                            var.builtIn() ? "Built-in expression variable" : "Project expression variable",
                            var.description(),
                            false,
                            replaceStart,
                            cursor));
                }
            }
            return items;
        }
        return List.of();
    }

    private static boolean isVarChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-';
    }

    private static boolean isExpressionVarBoundary(char c) {
        return Character.isWhitespace(c) || c == '(' || c == '!' || c == '=' || c == '<' || c == '>'
                || c == '&' || c == '|' || c == '+' || c == '-' || c == '*' || c == '/' || c == ',' || c == ':';
    }

    private static boolean[] grow(boolean[] arr) {
        boolean[] next = new boolean[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }

    private static int[] grow(int[] arr) {
        int[] next = new int[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }

    private static char[] grow(char[] arr) {
        char[] next = new char[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }
}
