package io.pickleflow.processor;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Compiles Cucumber Expressions and raw regular expressions from {@code @Step} annotations into anchored Java
 * regular expressions plus parameter type names, validating syntax at compile time.
 */
final class ExpressionCompiler {

    record Compiled(String regex, List<String> paramNames, boolean regexMode) {}

    record Result(@Nullable Compiled compiled, @Nullable String error) {
        boolean isSuccess() {
            return compiled != null;
        }
    }

    private static final Map<String, List<String>> BUILT_INS = builtIns();

    private ExpressionCompiler() {}

    static Result compile(String pattern, Map<String, List<String>> customParameters) {
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(customParameters, "customParameters");
        if (pattern.isEmpty()) {
            return new Result(null, "Step pattern must not be empty");
        }
        if (pattern.startsWith("^") || pattern.endsWith("$")) {
            try {
                Pattern compiled = Pattern.compile(pattern);
                int count = compiled.matcher("").groupCount();
                List<String> names = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    names.add("");
                }
                return new Result(new Compiled(pattern, List.copyOf(names), true), null);
            } catch (PatternSyntaxException e) {
                return new Result(null, "Invalid step regex '" + pattern + "': " + e.getMessage());
            }
        }

        Map<String, List<String>> params = new HashMap<>(BUILT_INS);
        params.putAll(customParameters);

        StringBuilder regex = new StringBuilder(pattern.length() * 2 + 2);
        regex.append('^');
        List<String> paramNames = new ArrayList<>();
        int len = pattern.length();
        int i = 0;
        while (i < len) {
            char c = pattern.charAt(i);
            if (Character.isWhitespace(c)) {
                appendRegexEscaped(regex, c);
                i++;
                continue;
            }
            if (c == '\\') {
                if (i + 1 >= len) {
                    return new Result(null, "Dangling backslash in step expression: " + pattern);
                }
                appendRegexEscaped(regex, pattern.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '{') {
                int close = findClosingBrace(pattern, i + 1);
                if (close < 0) {
                    return new Result(null, "Unclosed '{' in step expression: " + pattern);
                }
                String paramName = pattern.substring(i + 1, close);
                List<String> regexps = params.get(paramName);
                if (regexps == null || regexps.isEmpty()) {
                    return new Result(null, "Unknown parameter type '{" + paramName + "}' in step expression: " + pattern);
                }
                appendParameterPattern(regex, regexps);
                paramNames.add(paramName);
                i = close + 1;
                continue;
            }
            if (c == '}') {
                return new Result(null, "Unmatched '}' in step expression: " + pattern);
            }
            int runEnd = findWordRunEnd(pattern, i);
            String runError = appendWordRun(regex, pattern, i, runEnd);
            if (runError != null) {
                return new Result(null, runError);
            }
            i = runEnd;
        }
        regex.append('$');

        String regexText = regex.toString();
        try {
            Pattern.compile(regexText);
            return new Result(new Compiled(regexText, List.copyOf(paramNames), false), null);
        } catch (PatternSyntaxException e) {
            return new Result(null, "Compiled regex failed for step expression '" + pattern + "': " + e.getMessage());
        }
    }

    private static int findClosingBrace(String expr, int from) {
        int i = from;
        while (i < expr.length()) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '}') {
                return i;
            }
            if (c == '{') {
                return -1;
            }
            i++;
        }
        return -1;
    }

    private static int findWordRunEnd(String expr, int from) {
        int i = from;
        while (i < expr.length()) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i = Math.min(expr.length(), i + 2);
                continue;
            }
            if (Character.isWhitespace(c) || c == '{' || c == '}') {
                break;
            }
            i++;
        }
        return i;
    }

    private static @Nullable String appendWordRun(StringBuilder out, String expr, int from, int to) {
        List<String> alternatives = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean hasSlash = false;
        int i = from;
        while (i < to) {
            char c = expr.charAt(i);
            if (c == '\\') {
                if (i + 1 >= to) {
                    return "Dangling backslash in step expression: " + expr;
                }
                appendRegexEscaped(current, expr.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '/') {
                hasSlash = true;
                alternatives.add(current.toString());
                current.setLength(0);
                i++;
                continue;
            }
            if (c == '(') {
                int close = findClosingParen(expr, i + 1, to);
                if (close < 0) {
                    return "Unclosed '(' in step expression: " + expr;
                }
                current.append("(?:");
                String optErr = appendOptionalBody(current, expr, i + 1, close);
                if (optErr != null) {
                    return optErr;
                }
                current.append(")?");
                i = close + 1;
                continue;
            }
            if (c == ')') {
                return "Unmatched ')' in step expression: " + expr;
            }
            appendRegexEscaped(current, c);
            i++;
        }
        alternatives.add(current.toString());

        boolean validAlternation = hasSlash && alternatives.stream().noneMatch(String::isEmpty);
        if (validAlternation) {
            out.append("(?:");
            for (int a = 0; a < alternatives.size(); a++) {
                if (a > 0) {
                    out.append('|');
                }
                out.append(alternatives.get(a));
            }
            out.append(')');
        } else if (hasSlash) {
            for (int a = 0; a < alternatives.size(); a++) {
                if (a > 0) {
                    out.append('/');
                }
                out.append(alternatives.get(a));
            }
        } else {
            out.append(alternatives.get(0));
        }
        return null;
    }

    private static int findClosingParen(String expr, int from, int limit) {
        int i = from;
        while (i < limit) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == ')') {
                return i;
            }
            if (c == '(') {
                return -1;
            }
            i++;
        }
        return -1;
    }

    private static @Nullable String appendOptionalBody(StringBuilder out, String expr, int from, int to) {
        int i = from;
        while (i < to) {
            char c = expr.charAt(i);
            if (c == '\\') {
                if (i + 1 >= to) {
                    return "Dangling backslash inside optional group in step expression: " + expr;
                }
                appendRegexEscaped(out, expr.charAt(i + 1));
                i += 2;
                continue;
            }
            appendRegexEscaped(out, c);
            i++;
        }
        return null;
    }

    private static void appendParameterPattern(StringBuilder out, List<String> regexps) {
        out.append('(');
        for (int i = 0; i < regexps.size(); i++) {
            if (i > 0) {
                out.append('|');
            }
            out.append("(?:");
            appendNonCapturing(out, regexps.get(i));
            out.append(')');
        }
        out.append(')');
    }

    private static void appendNonCapturing(StringBuilder out, String regexp) {
        boolean inCharClass = false;
        int len = regexp.length();
        for (int i = 0; i < len; i++) {
            char c = regexp.charAt(i);
            if (c == '\\' && i + 1 < len) {
                out.append(c).append(regexp.charAt(i + 1));
                i++;
                continue;
            }
            if (c == '[' && !inCharClass) {
                inCharClass = true;
                out.append(c);
                continue;
            }
            if (c == ']' && inCharClass) {
                inCharClass = false;
                out.append(c);
                continue;
            }
            if (c == '(' && !inCharClass) {
                if (i + 1 < len && regexp.charAt(i + 1) == '?') {
                    out.append(c);
                } else {
                    out.append("(?:");
                }
                continue;
            }
            out.append(c);
        }
    }

    private static void appendRegexEscaped(StringBuilder out, char c) {
        switch (c) {
            case '.', '*', '+', '?', '^', '$', '|', '(', ')', '[', ']', '{', '}', '\\' -> out.append('\\').append(c);
            default -> out.append(c);
        }
    }

    private static Map<String, List<String>> builtIns() {
        Map<String, List<String>> map = new HashMap<>();
        map.put("int", List.of("-?\\d+"));
        map.put("byte", List.of("-?\\d+"));
        map.put("short", List.of("-?\\d+"));
        map.put("long", List.of("-?\\d+"));
        map.put("biginteger", List.of("-?\\d+"));
        String floating = "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?";
        map.put("float", List.of(floating));
        map.put("double", List.of(floating));
        map.put("bigdecimal", List.of(floating));
        map.put("word", List.of("[^\\s]+"));
        map.put("string", List.of(
                "\"(?:[^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"",
                "'(?:[^'\\\\]*(?:\\\\.[^'\\\\]*)*)'"));
        map.put("", List.of(".+"));
        return Map.copyOf(map);
    }
}
