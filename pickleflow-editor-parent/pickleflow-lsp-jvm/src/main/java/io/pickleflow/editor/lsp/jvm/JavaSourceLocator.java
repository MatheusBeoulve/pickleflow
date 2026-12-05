package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.SourceLocation;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves JVM binary class and method names back to {@link SourceLocation}s in {@code .java} files. */
final class JavaSourceLocator {

    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    private JavaSourceLocator() {}

    static Optional<SourceLocation> findType(List<Path> sourceRoots, String binaryClassName) {
        return locate(sourceRoots, binaryClassName, null, -1);
    }

    static Optional<SourceLocation> findMethod(List<Path> sourceRoots, String binaryClassName, String methodName) {
        return findMethod(sourceRoots, binaryClassName, methodName, -1);
    }

    static Optional<SourceLocation> findMethod(List<Path> sourceRoots,
                                               String binaryClassName,
                                               String methodName,
                                               int parameterCount) {
        return locate(sourceRoots, binaryClassName, Objects.requireNonNull(methodName, "methodName"), parameterCount);
    }

    private static Optional<SourceLocation> locate(List<Path> sourceRoots,
                                                   String binaryClassName,
                                                   @Nullable String methodName,
                                                   int parameterCount) {
        Objects.requireNonNull(sourceRoots, "sourceRoots");
        Objects.requireNonNull(binaryClassName, "binaryClassName");
        if (sourceRoots.isEmpty()) {
            return Optional.empty();
        }
        int dollar = binaryClassName.indexOf('$');
        String topLevel = dollar >= 0 ? binaryClassName.substring(0, dollar) : binaryClassName;
        String simpleTarget = simpleName(binaryClassName);
        String relativePath = topLevel.replace('.', '/') + ".java";

        for (Path root : sourceRoots) {
            Path file = root.resolve(relativePath);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                if (Files.size(file) > MAX_FILE_BYTES) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                int typeLine = findTypeLine(lines, simpleTarget);
                if (methodName != null) {
                    int startIdx = dollar >= 0 && typeLine >= 1 ? typeLine - 1 : 0;
                    int endIdx = dollar >= 0 && typeLine >= 1
                            ? findBlockEndLine(lines, startIdx)
                            : lines.size() - 1;
                    int line = findMethodLine(lines, methodName, parameterCount, startIdx, endIdx);
                    if (line >= 1) {
                        return Optional.of(SourceLocation.of(file.toUri(), line));
                    }
                }
                return Optional.of(SourceLocation.of(file.toUri(), Math.max(1, typeLine)));
            } catch (IOException ignored) {
                // try next root
            }
        }
        return Optional.empty();
    }

    private static int findTypeLine(List<String> lines, String simpleName) {
        Pattern pattern = Pattern.compile("\\b(?:class|interface|@interface|record|enum)\\s+"
                + Pattern.quote(simpleName) + "\\b");
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                continue;
            }
            if (pattern.matcher(line).find()) {
                return i + 1;
            }
        }
        return -1;
    }

    private static int findBlockEndLine(List<String> lines, int startLineIdx) {
        int braceDepth = 0;
        boolean entered = false;
        boolean inBlockComment = false;
        for (int lineIdx = startLineIdx; lineIdx < lines.size(); lineIdx++) {
            String line = lines.get(lineIdx);
            boolean inString = false;
            boolean inChar = false;
            boolean escaped = false;
            for (int col = 0; col < line.length(); col++) {
                char c = line.charAt(col);
                if (inBlockComment) {
                    if (c == '*' && col + 1 < line.length() && line.charAt(col + 1) == '/') {
                        inBlockComment = false;
                        col++;
                    }
                    continue;
                }
                if (inString) {
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inString = false;
                    }
                    continue;
                }
                if (inChar) {
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '\'') {
                        inChar = false;
                    }
                    continue;
                }
                if (c == '/' && col + 1 < line.length()) {
                    char next = line.charAt(col + 1);
                    if (next == '/') {
                        break;
                    }
                    if (next == '*') {
                        inBlockComment = true;
                        col++;
                        continue;
                    }
                }
                if (c == '"') {
                    inString = true;
                } else if (c == '\'') {
                    inChar = true;
                } else if (c == '{') {
                    braceDepth++;
                    entered = true;
                } else if (c == '}' && braceDepth > 0) {
                    braceDepth--;
                    if (entered && braceDepth == 0) {
                        return lineIdx;
                    }
                }
            }
        }
        return lines.size() - 1;
    }

    private static int findMethodLine(List<String> lines,
                                      String methodName,
                                      int expectedParamCount,
                                      int startLineIdx,
                                      int endLineIdx) {
        Pattern pattern = Pattern.compile("(?<![.\\w])" + Pattern.quote(methodName) + "\\s*\\(");
        int firstCandidate = -1;
        for (int i = startLineIdx; i <= endLineIdx && i < lines.size(); i++) {
            String line = lines.get(i);
            int codeStart = skipLeadingAnnotations(line);
            if (codeStart >= line.length()) {
                continue;
            }
            String remainder = line.substring(codeStart).stripLeading();
            if (remainder.startsWith("//") || remainder.startsWith("*") || remainder.startsWith("/*")
                    || remainder.startsWith("import ") || remainder.startsWith("package ")
                    || remainder.startsWith("return ")) {
                continue;
            }
            Matcher matcher = pattern.matcher(line);
            matcher.region(codeStart, line.length());
            if (!matcher.find() || isCallPrefix(line, codeStart, matcher.start())) {
                continue;
            }
            int openParen = line.indexOf('(', matcher.start());
            int count = countDeclarationParameters(lines, i, openParen);
            if (count < 0) {
                continue;
            }
            int lineNumber = i + 1;
            if (expectedParamCount < 0) {
                return lineNumber;
            }
            if (firstCandidate < 0) {
                firstCandidate = lineNumber;
            }
            if (count == expectedParamCount) {
                return lineNumber;
            }
        }
        return firstCandidate;
    }

    private static int skipLeadingAnnotations(String line) {
        int i = 0;
        int len = line.length();
        while (i < len) {
            while (i < len && Character.isWhitespace(line.charAt(i))) {
                i++;
            }
            if (i >= len || line.charAt(i) != '@' || line.startsWith("@interface", i)) {
                break;
            }
            i++;
            while (i < len && (Character.isJavaIdentifierPart(line.charAt(i)) || line.charAt(i) == '.')) {
                i++;
            }
            while (i < len && Character.isWhitespace(line.charAt(i))) {
                i++;
            }
            if (i < len && line.charAt(i) == '(') {
                int depth = 0;
                boolean inString = false;
                boolean inChar = false;
                boolean escaped = false;
                while (i < len) {
                    char c = line.charAt(i);
                    if (inString) {
                        if (escaped) {
                            escaped = false;
                        } else if (c == '\\') {
                            escaped = true;
                        } else if (c == '"') {
                            inString = false;
                        }
                    } else if (inChar) {
                        if (escaped) {
                            escaped = false;
                        } else if (c == '\\') {
                            escaped = true;
                        } else if (c == '\'') {
                            inChar = false;
                        }
                    } else if (c == '"') {
                        inString = true;
                    } else if (c == '\'') {
                        inChar = true;
                    } else if (c == '(') {
                        depth++;
                    } else if (c == ')') {
                        depth--;
                        if (depth == 0) {
                            i++;
                            break;
                        }
                    }
                    i++;
                }
            }
        }
        return i;
    }

    private static int countDeclarationParameters(List<String> lines, int startLine, int openParenIndex) {
        int parenDepth = 0;
        int angleDepth = 0;
        int commas = 0;
        boolean hasContent = false;
        boolean inBlockComment = false;
        int endLine = -1;
        int afterCloseCol = -1;
        outer:
        for (int lineIdx = startLine; lineIdx < lines.size(); lineIdx++) {
            String line = lines.get(lineIdx);
            int startCol = lineIdx == startLine ? openParenIndex : 0;
            boolean inString = false;
            boolean inChar = false;
            boolean escaped = false;
            for (int col = startCol; col < line.length(); col++) {
                char c = line.charAt(col);
                if (inBlockComment) {
                    if (c == '*' && col + 1 < line.length() && line.charAt(col + 1) == '/') {
                        inBlockComment = false;
                        col++;
                    }
                    continue;
                }
                if (inString) {
                    if (parenDepth == 1) {
                        hasContent = true;
                    }
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inString = false;
                    }
                    continue;
                }
                if (inChar) {
                    if (parenDepth == 1) {
                        hasContent = true;
                    }
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '\'') {
                        inChar = false;
                    }
                    continue;
                }
                if (c == '/' && col + 1 < line.length()) {
                    char next = line.charAt(col + 1);
                    if (next == '/') {
                        break;
                    }
                    if (next == '*') {
                        inBlockComment = true;
                        col++;
                        continue;
                    }
                }
                if (c == '"') {
                    inString = true;
                    if (parenDepth == 1) {
                        hasContent = true;
                    }
                    continue;
                }
                if (c == '\'') {
                    inChar = true;
                    if (parenDepth == 1) {
                        hasContent = true;
                    }
                    continue;
                }
                if (c == '(') {
                    parenDepth++;
                } else if (c == ')') {
                    parenDepth--;
                    if (parenDepth == 0) {
                        endLine = lineIdx;
                        afterCloseCol = col + 1;
                        break outer;
                    }
                } else if (parenDepth == 1) {
                    if (c == '<') {
                        angleDepth++;
                    } else if (c == '>' && angleDepth > 0) {
                        angleDepth--;
                    } else if (c == ',' && angleDepth == 0) {
                        commas++;
                    } else if (!Character.isWhitespace(c)) {
                        hasContent = true;
                    }
                }
            }
        }
        if (endLine < 0) {
            return -1;
        }
        String tail = lines.get(endLine).substring(afterCloseCol).stripLeading();
        if (!isDeclarationTail(tail)) {
            return -1;
        }
        return hasContent ? commas + 1 : 0;
    }

    private static boolean isDeclarationTail(String tail) {
        if (tail.isEmpty() || tail.startsWith("{") || tail.startsWith("//") || tail.startsWith("/*")) {
            return true;
        }
        return startsWithKeyword(tail, "throws") || startsWithKeyword(tail, "default");
    }

    private static boolean startsWithKeyword(String text, String keyword) {
        if (!text.startsWith(keyword)) {
            return false;
        }
        return text.length() == keyword.length() || !Character.isJavaIdentifierPart(text.charAt(keyword.length()));
    }

    private static boolean isCallPrefix(String line, int minIndex, int matchStart) {
        int end = matchStart - 1;
        while (end >= minIndex && Character.isWhitespace(line.charAt(end))) {
            end--;
        }
        if (end < minIndex) {
            return false;
        }
        char prev = line.charAt(end);
        if ("(=,!?:&|+-*/".indexOf(prev) >= 0) {
            return true;
        }
        if (Character.isJavaIdentifierPart(prev)) {
            int start = end;
            while (start > minIndex && Character.isJavaIdentifierPart(line.charAt(start - 1))) {
                start--;
            }
            String word = line.substring(start, end + 1);
            return switch (word) {
                case "new", "if", "while", "for", "switch", "catch", "return", "throw", "else", "assert" -> true;
                default -> false;
            };
        }
        return false;
    }

    private static String simpleName(String binaryClassName) {
        int dollar = binaryClassName.lastIndexOf('$');
        if (dollar >= 0 && dollar + 1 < binaryClassName.length()) {
            return binaryClassName.substring(dollar + 1);
        }
        int dot = binaryClassName.lastIndexOf('.');
        return dot >= 0 && dot + 1 < binaryClassName.length() ? binaryClassName.substring(dot + 1) : binaryClassName;
    }
}
