package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * What a language reads of DocStrings: the content types it knows, each DocString of a tree with its language, and
 * where in the text a problem its language finds is.
 */
final class DocStringChecks {

    private DocStringChecks() {}

    static List<String> collectDocStringTypes(List<String> declared, DocStringLanguages languages) {
        Set<String> seen = new HashSet<>();
        List<String> merged = new ArrayList<>();
        for (String type : declared) {
            addDocStringType(type, seen, merged);
        }
        for (DocStringLanguage lang : languages.languages()) {
            for (String type : lang.contentTypes()) {
                addDocStringType(type, seen, merged);
            }
        }
        return List.copyOf(merged);
    }

    /** Adds {@code type} unless one equal to it ignoring case and surrounding spaces, as languages match, was. */
    private static void addDocStringType(String type, Set<String> seen, List<String> merged) {
        if (seen.add(type.strip().toLowerCase(Locale.ROOT))) {
            merged.add(type);
        }
    }

    static void collect(SyntaxTree tree, SyntaxNode node, DocStringLanguages docStringLanguages,
                        List<DocStringInjection> injections) {
        if (node.kind() == NodeKind.DOC_STRING) {
            injections.add(DocStringInjection.of(tree, node, docStringLanguages));
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                switch (inner.kind()) {
                    case FILE, FEATURE, RULE, BACKGROUND, SCENARIO, STEP, DOC_STRING, ERROR ->
                            collect(tree, inner, docStringLanguages, injections);
                    default -> {
                        // no DocStrings inside tags, descriptions, examples or data tables
                    }
                }
            }
        }
    }

    /** A problem on line {@code n} of the content, at that line; at the opening fence when its line is unknown. */
    static Diagnostic docStringProblem(DocStringInjection injection, DocStringProblem problem) {
        String content = injection.content();
        int start = -1;
        if (problem.line() > 0) {
            start = 0;
            for (int line = 1; line < problem.line() && start >= 0; line++) {
                int newline = content.indexOf('\n', start);
                start = newline < 0 ? -1 : newline + 1;
            }
        }
        String type = Objects.requireNonNullElse(injection.contentType(), "");
        if (start < 0) {
            SyntaxToken fence = injection.node().token(TokenKind.DOCSTRING_FENCE);
            if (fence == null) {
                throw new IllegalStateException(injection.node() + " has no opening fence");
            }
            return Diagnostic.of(Problem.DOCSTRING_INVALID, fence.offset(), fence.end(), "contentType", type,
                    "reason", problem.message());
        }
        int lineEnd = content.indexOf('\n', start);
        int end = lineEnd < 0 ? content.length() : lineEnd;
        int offset = injection.documentOffset(start);
        return Diagnostic.of(Problem.DOCSTRING_INVALID, offset, Math.max(injection.documentOffset(end), offset + 1),
                "contentType", type, "reason", problem.message());
    }
}
