package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the steps of a document match: the problems of those that match no step definition, more than one, or with the
 * wrong argument; the spans of their arguments, for highlighting; and the match of each step, for hovers.
 *
 * @param diagnostics   the step problems, in document order
 * @param arguments     the spans of the matched steps' arguments
 * @param matchesByStep the match of each step that has exactly one
 */
record StepAnalysis(List<Diagnostic> diagnostics, List<StepMatcher.Span> arguments,
                    Map<SyntaxNode, StepMatcher.Match> matchesByStep) {

    static final StepAnalysis EMPTY = new StepAnalysis(List.of(), List.of(), Map.of());

    /**
     * @param matcher the step definitions to match
     * @param tree    a parsed document
     * @return what its steps match
     */
    static StepAnalysis of(StepMatcher matcher, SyntaxTree tree) {
        if (matcher.isEmpty()) {
            return StepAnalysis.EMPTY;
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<StepMatcher.Span> arguments = new ArrayList<>();
        IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep = new IdentityHashMap<>();
        collect(matcher, tree.root(), diagnostics, arguments, matchesByStep);
        if (diagnostics.isEmpty() && arguments.isEmpty() && matchesByStep.isEmpty()) {
            return StepAnalysis.EMPTY;
        }
        return new StepAnalysis(
                diagnostics.isEmpty() ? List.of() : List.copyOf(diagnostics),
                arguments.isEmpty() ? List.of() : List.copyOf(arguments),
                matchesByStep.isEmpty() ? Map.of() : Collections.unmodifiableMap(matchesByStep));
    }

    private static void collect(StepMatcher matcher, SyntaxNode node, List<Diagnostic> diagnostics,
                                List<StepMatcher.Span> arguments,
                                     IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FILE, FEATURE, RULE -> collect(matcher, inner, diagnostics, arguments, matchesByStep);
                case BACKGROUND, SCENARIO -> analyzeSteps(matcher, inner, diagnostics, arguments, matchesByStep);
                default -> {
                    // skip ERROR, TAGS, DESCRIPTION, etc.
                }
            }
        }
    }

    private static void analyzeSteps(StepMatcher matcher, SyntaxNode container, List<Diagnostic> diagnostics,
                                     List<StepMatcher.Span> arguments,
                                         IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep) {
        StepKeyword effective = null;
        boolean outline = ScenarioOutlines.isOutline(container);
        for (SyntaxElement child : container.rawChildren()) {
            if (!(child instanceof SyntaxNode stepNode) || stepNode.kind() != NodeKind.STEP) {
                continue;
            }
            SyntaxToken kwToken = stepNode.keyword();
            StepKeyword rawKeyword = kwToken != null ? kwToken.kind().stepKeyword() : null;
            StepKeyword passedKeyword;
            if (rawKeyword == StepKeyword.GIVEN || rawKeyword == StepKeyword.WHEN || rawKeyword == StepKeyword.THEN) {
                effective = rawKeyword;
                passedKeyword = rawKeyword;
            } else if (rawKeyword == StepKeyword.AND || rawKeyword == StepKeyword.BUT) {
                passedKeyword = effective;
            } else {
                passedKeyword = null;
            }

            SyntaxToken stepText = stepNode.token(TokenKind.STEP_TEXT);
            if (stepText == null) {
                continue;
            }
            SyntaxNode tableNode = stepNode.node(NodeKind.DATA_TABLE);
            SyntaxNode docStringNode = stepNode.node(NodeKind.DOC_STRING);
            StepType.Argument foundArg = tableNode != null ? StepType.Argument.DATA_TABLE
                    : (docStringNode != null ? StepType.Argument.DOC_STRING : StepType.Argument.NONE);
            SyntaxNode attachmentNode = tableNode != null ? tableNode : docStringNode;

            List<StepMatcher.Match> matches = matcher.match(passedKeyword, stepText.text(), stepText.offset(),
                    outline);
            if (matches.size() > 1) {
                List<StepMatcher.Match> disambiguated = new ArrayList<>();
                for (StepMatcher.Match candidate : matches) {
                    if (acceptsArgument(candidate.stepType().argument(), foundArg)) {
                        disambiguated.add(candidate);
                    }
                }
                if (disambiguated.size() == 1) {
                    matches = disambiguated;
                }
            }

            if (matches.isEmpty()) {
                diagnostics.add(Diagnostic.of(Problem.STEP_UNIMPLEMENTED, stepText.offset(), stepText.end(),
                        "text", stepText.text()));
                continue;
            }
            if (matches.size() > 1) {
                List<String> patterns = new ArrayList<>(matches.size());
                for (StepMatcher.Match match : matches) {
                    patterns.add(match.stepType().pattern());
                }
                diagnostics.add(Diagnostic.of(Problem.STEP_AMBIGUOUS, stepText.offset(), stepText.end(),
                        "text", stepText.text(), "patterns", String.join(",", patterns)));
                continue;
            }

            StepMatcher.Match matched = matches.get(0);
            matchesByStep.put(stepNode, matched);
            for (StepMatcher.Argument arg : matched.arguments()) {
                StepMatcher.Span argText = arg.text();
                if (argText != null && argText.offset() < argText.end()) {
                    arguments.add(argText);
                }
            }
            StepType stepType = matched.stepType();
            if (!acceptsArgument(stepType.argument(), foundArg)) {
                int start = attachmentNode != null ? attachmentNode.offset() : stepText.offset();
                int end = attachmentNode != null ? attachmentNode.end() : stepText.end();
                diagnostics.add(Diagnostic.of(Problem.STEP_ARGUMENT_MISMATCH, start, end,
                        "pattern", stepType.pattern(),
                        "expected", argumentCode(stepType.argument()),
                        "found", argumentCode(foundArg)));
            }
            if (stepType.deprecated()) {
                diagnostics.add(Diagnostic.of(Problem.STEP_DEPRECATED, stepText.offset(), stepText.end(),
                        "pattern", stepType.pattern(),
                        "reason", stepType.deprecatedReason()));
            }
        }
    }

    private static boolean acceptsArgument(StepType.Argument expected, StepType.Argument found) {
        return expected == StepType.Argument.ANY || expected == found;
    }

    private static String argumentCode(StepType.Argument argument) {
        return switch (argument) {
            case DATA_TABLE -> "table";
            case DOC_STRING -> "docString";
            case NONE, ANY -> "none";
        };
    }
}
