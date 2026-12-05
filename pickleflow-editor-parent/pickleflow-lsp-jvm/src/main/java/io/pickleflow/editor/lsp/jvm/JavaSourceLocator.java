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
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                if (methodName != null) {
                    int line = findMethodLine(lines, methodName, parameterCount);
                    if (line >= 1) {
                        return Optional.of(SourceLocation.of(file.toUri(), line));
                    }
                }
                int typeLine = findTypeLine(lines, simpleTarget);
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
        return 1;
    }

    private static int findMethodLine(List<String> lines, String methodName, int expectedParamCount) {
        Pattern pattern = Pattern.compile("(?<![.\\w])" + Pattern.quote(methodName) + "\\s*\\(");
        int firstCandidate = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")
                    || trimmed.startsWith("import ") || trimmed.startsWith("package ")
                    || trimmed.startsWith("@") || trimmed.startsWith("return ")) {
                continue;
            }
            Matcher matcher = pattern.matcher(line);
            if (!matcher.find()) {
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

    private static int countDeclarationParameters(List<String> lines, int startLine, int openParenIndex) {
        int parenDepth = 0;
        int angleDepth = 0;
        int commas = 0;
        boolean hasContent = false;
        int endLine = -1;
        int afterCloseCol = -1;
        outer:
        for (int lineIdx = startLine; lineIdx < lines.size(); lineIdx++) {
            String line = lines.get(lineIdx);
            int startCol = lineIdx == startLine ? openParenIndex : 0;
            for (int col = startCol; col < line.length(); col++) {
                char c = line.charAt(col);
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
        if (tail.startsWith(";") || tail.startsWith(".")) {
            return -1;
        }
        return hasContent ? commas + 1 : 0;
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
