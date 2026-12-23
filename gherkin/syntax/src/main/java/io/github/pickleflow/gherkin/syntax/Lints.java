package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@link Problem.Group#LINT} checks: valid Gherkin that is probably not what its writer means.
 */
final class Lints {

    private Lints() {}

    static List<Diagnostic> of(SyntaxTree tree) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        boolean hasFeatures = false;
        Map<String, Diagnostic.Range> names = new HashMap<>();
        for (SyntaxElement child : tree.root().rawChildren()) {
            if (!(child instanceof SyntaxNode feature) || feature.kind() != NodeKind.FEATURE) {
                continue;
            }
            hasFeatures = true;
            if (!tree.extended(feature)) {
                annotationsWithoutHeader(feature, diagnostics);
            }
            SyntaxToken name = feature.token(TokenKind.NAME);
            if (name != null) {
                String featureName = name.text();
                Diagnostic.Range first = names.putIfAbsent(featureName, header(feature));
                if (first != null) {
                    diagnostics.add(Diagnostic.of(Problem.FEATURE_NAME_REPEATED, name.offset(), name.end(), "name",
                            featureName).relatedTo(first));
                }
            }
            elements(feature, diagnostics);
        }
        if (!hasFeatures && tree.errors().isEmpty()) {
            diagnostics.add(Diagnostic.of(Problem.NO_FEATURE, 0, tree.text().length()));
        }
        return diagnostics;
    }

    /** Names and steps of a feature, its rules and scenarios. */
    private static void elements(SyntaxNode node, List<Diagnostic> diagnostics) {
        String element = switch (node.kind()) {
            case FEATURE -> "feature";
            case RULE -> "rule";
            case SCENARIO -> "scenario";
            default -> "";
        };
        if (!element.isEmpty()) {
            Diagnostic.Range header = header(node);
            SyntaxToken name = node.token(TokenKind.NAME);
            if (name == null) {
                diagnostics.add(Diagnostic.of(Problem.NAME_MISSING, header.offset(), header.end(), "element", element));
            }
            if (node.kind() == NodeKind.SCENARIO && node.node(NodeKind.STEP) == null) {
                diagnostics.add(Diagnostic.of(Problem.SCENARIO_WITHOUT_STEPS, header.offset(), header.end(), "name",
                        name != null ? name.text() : ""));
            }
            if (node.kind() == NodeKind.SCENARIO && node.token(TokenKind.SCENARIO_OUTLINE_KEYWORD) != null
                    && node.node(NodeKind.EXAMPLES) == null) {
                diagnostics.add(Diagnostic.of(Problem.OUTLINE_WITHOUT_EXAMPLES, header.offset(), header.end(), "name",
                        name != null ? name.text() : ""));
            }
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner
                    && (inner.kind() == NodeKind.RULE || inner.kind() == NodeKind.SCENARIO)) {
                elements(inner, diagnostics);
            }
        }
    }

    /** Tag lines of a standard feature written as Extended Gherkin: a tag with an opening parenthesis. */
    private static void annotationsWithoutHeader(SyntaxNode node, List<Diagnostic> diagnostics) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case TAGS -> {
                    if (hasAnnotationTag(inner)) {
                        diagnostics.add(Diagnostic.of(Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, inner.offset(),
                                inner.end()));
                    }
                }
                case RULE, BACKGROUND, SCENARIO, EXAMPLES -> annotationsWithoutHeader(inner, diagnostics);
                default -> {
                    // no tags inside steps, descriptions, backgrounds or error nodes
                }
            }
        }
    }

    private static boolean hasAnnotationTag(SyntaxNode node) {
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token when token.kind() == TokenKind.TAG -> {
                    int len = token.length();
                    for (int i = 1; i < len; i++) {
                        if (token.charAt(i) == '(') {
                            return true;
                        }
                    }
                }
                case SyntaxToken token -> {
                    // other tokens
                }
                case SyntaxNode inner -> {
                    if (hasAnnotationTag(inner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** An element's header line: its keyword, colon and name. */
    private static Diagnostic.Range header(SyntaxNode element) {
        int start = -1;
        int end = -1;
        for (SyntaxElement child : element.rawChildren()) {
            if (child instanceof SyntaxToken token && (token.kind().isHeaderKeyword() || token.kind() == TokenKind.COLON
                    || token.kind() == TokenKind.NAME)) {
                start = start < 0 ? token.offset() : start;
                end = token.end();
            }
        }
        return start < 0 ? new Diagnostic.Range(element.offset(), element.end()) : new Diagnostic.Range(start, end);
    }
}
