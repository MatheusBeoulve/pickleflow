package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * What the steps of a document match: the problems of those that match no step definition, more than one, one only
 * under another keyword, or with the wrong argument; the spans of their arguments, for highlighting; and the match of
 * each step, for hovers. A step of a Scenario Outline that matches nothing as written is matched as each row of its
 * Examples fills it in: it is unimplemented only when a row's step matches no definition, such as a regular
 * expression's that cannot take {@code <count>} for {@code (\d+)}. A step that no definition for its keyword matches
 * is matched against the definitions for the other keywords, and runs with the one it matches there, with a
 * {@link Problem#STEP_KEYWORD_MISMATCH} warning. A step matching none, but a definition whose parameter types reject
 * some of its values, has those values {@linkplain Problem#STEP_ARGUMENT_INVALID told of} rather than being
 * unimplemented, and one only definitions narrowed away from it match is {@linkplain Problem#STEP_FILTERED_OUT
 * filtered out}. Step definitions declaring {@link StepType#where()} are narrowed against the enclosing feature, rule,
 * scenario, and Examples tags, and {@linkplain StepMatcher#specialized specialize} those that apply everywhere: a step
 * is ambiguous only when, for a scenario (or Examples) it runs in, more than one definition is left.
 *
 * @param diagnostics   the step problems, in document order
 * @param arguments     the spans of the matched steps' arguments
 * @param matchesByStep the match of each step that has exactly one
 */
record StepAnalysis(List<Diagnostic> diagnostics, List<StepMatcher.Span> arguments,
                    Map<SyntaxNode, StepMatcher.Match> matchesByStep) {

    static final StepAnalysis EMPTY = new StepAnalysis(List.of(), List.of(), Map.of());
    private static final QueryExpression NON_MATCHING = target -> false;
    private static final Scenario EMPTY_SCENARIO = new Scenario("", "", List.of(), List.of(), List.of());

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
        Map<String, @Nullable QueryExpression> filterCache = new HashMap<>();
        collect(matcher, tree, tree.root(), null, null, diagnostics, arguments, matchesByStep, filterCache);
        if (diagnostics.isEmpty() && arguments.isEmpty() && matchesByStep.isEmpty()) {
            return StepAnalysis.EMPTY;
        }
        return new StepAnalysis(
                diagnostics.isEmpty() ? List.of() : List.copyOf(diagnostics),
                arguments.isEmpty() ? List.of() : List.copyOf(arguments),
                matchesByStep.isEmpty() ? Map.of() : Collections.unmodifiableMap(matchesByStep));
    }

    /**
     * What the steps of {@code container}, a Background or a scenario, match where they run in {@code targets} alone,
     * as a run resolves them for one scenario.
     *
     * @param matcher   the step definitions to match
     * @param tree      a parsed document
     * @param container a Background or scenario node of {@code tree}
     * @param targets   where its steps run
     * @return what its steps match there
     */
    static StepAnalysis of(StepMatcher matcher, SyntaxTree tree, SyntaxNode container, List<QueryTarget> targets) {
        if (matcher.isEmpty()) {
            return StepAnalysis.EMPTY;
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<StepMatcher.Span> arguments = new ArrayList<>();
        IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep = new IdentityHashMap<>();
        analyzeSteps(matcher, tree, container, targets, diagnostics, arguments, matchesByStep, new HashMap<>());
        return new StepAnalysis(List.copyOf(diagnostics), List.copyOf(arguments),
                Collections.unmodifiableMap(matchesByStep));
    }

    private static void collect(StepMatcher matcher,
                                SyntaxTree tree,
                                SyntaxNode node,
                                @Nullable Feature currentFeature,
                                @Nullable Rule currentRule,
                                List<Diagnostic> diagnostics,
                                List<StepMatcher.Span> arguments,
                                IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep,
                                Map<String, @Nullable QueryExpression> filterCache) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FILE -> collect(matcher, tree, inner, currentFeature, currentRule,
                        diagnostics, arguments, matchesByStep, filterCache);
                case FEATURE -> {
                    Feature feature = buildFeature(tree, inner);
                    collect(matcher, tree, inner, feature, null,
                            diagnostics, arguments, matchesByStep, filterCache);
                }
                case RULE -> {
                    Rule rule = buildRule(tree, inner);
                    collect(matcher, tree, inner, currentFeature, rule,
                            diagnostics, arguments, matchesByStep, filterCache);
                }
                case BACKGROUND -> {
                    List<QueryTarget> targets = backgroundTargets(tree, node, currentFeature, currentRule);
                    analyzeSteps(matcher, tree, inner, targets, diagnostics, arguments, matchesByStep, filterCache);
                }
                case SCENARIO -> {
                    List<QueryTarget> targets = scenarioTargets(tree, currentFeature, currentRule, inner);
                    analyzeSteps(matcher, tree, inner, targets, diagnostics, arguments, matchesByStep,
                            filterCache);
                }
                default -> {
                    // skip ERROR, TAGS, DESCRIPTION, etc.
                }
            }
        }
    }

    private static void analyzeSteps(StepMatcher matcher,
                                     SyntaxTree tree,
                                     SyntaxNode container,
                                     List<QueryTarget> targets,
                                     List<Diagnostic> diagnostics,
                                     List<StepMatcher.Span> arguments,
                                     IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep,
                                     Map<String, @Nullable QueryExpression> filterCache) {
        StepKeyword effective = null;
        boolean outline = ScenarioOutlines.isOutline(container);
        Predicate<StepType> applies = stepType -> appliesTo(stepType, targets, filterCache);
        List<Map<String, String>> rows = null;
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

            StepMatcher.Resolution resolution =
                    matcher.resolve(passedKeyword, stepText.text(), stepText.offset(), outline, applies);
            List<StepMatcher.Match> matches = resolution.matches();

            if (matches.isEmpty()) {
                Expansion expansion = new Expansion(stepText.text(), null);
                if (outline) {
                    if (rows == null) {
                        rows = exampleRows(tree, container);
                    }
                    expansion = unmatchedExpansion(matcher, passedKeyword, stepText.text(), rows, applies);
                }
                String unmatched = expansion.unmatched();
                // definitions it matches whatever their filters say: all narrowed away from where it runs
                List<StepMatcher.Match> filteredOut = unmatched == null ? List.of()
                        : matcher.resolve(passedKeyword, unmatched, 0, false, stepType -> true).matches();
                if (unmatched != null && !filteredOut.isEmpty()) {
                    diagnostics.add(Diagnostic.of(Problem.STEP_FILTERED_OUT, stepText.offset(), stepText.end(),
                                    "text", unmatched)
                            .withList("definitions", filteredOut.stream().map(match -> match.stepType().id()).toList())
                            .withList("filters", filteredOut.stream().map(match -> match.stepType().where()).toList()));
                } else if (unmatched != null) {
                    List<Diagnostic> invalid = invalidArguments(matcher, stepText, unmatched,
                            !unmatched.equals(stepText.text()), applies);
                    if (invalid.isEmpty()) {
                        diagnostics.add(Diagnostic.of(Problem.STEP_UNIMPLEMENTED, stepText.offset(), stepText.end(),
                                "text", unmatched));
                    } else {
                        diagnostics.addAll(invalid);
                    }
                } else if (expansion.otherKeyword() != null && passedKeyword != null) {
                    diagnostics.add(keywordMismatch(stepText, expansion.otherKeyword(), passedKeyword));
                }
                continue;
            }
            if (matches.size() > 1) {
                // decided for each scenario (or Examples) the step runs in, as a run decides it
                List<StepMatcher.Match> runs = runs(matches, foundArg, targets, filterCache);
                if (runs.size() > 1) {
                    diagnostics.add(Diagnostic.of(Problem.STEP_AMBIGUOUS, stepText.offset(), stepText.end(),
                                    "text", stepText.text())
                            .withList("definitions", runs.stream().map(match -> match.stepType().id()).toList())
                            .withList("patterns", runs.stream().map(match -> match.stepType().pattern()).toList()));
                    continue;
                }
                matches = runs;
            }

            StepMatcher.Match matched = matches.get(0);
            recordMatched(stepNode, matched, arguments, matchesByStep);
            StepType stepType = matched.stepType();
            if (resolution.otherKeyword() && passedKeyword != null) {
                diagnostics.add(keywordMismatch(stepText, stepType, passedKeyword));
            }
            if (outline) {
                // a step that matches as written, its <placeholders> standing for any value, may not as a row fills it
                if (rows == null) {
                    rows = exampleRows(tree, container);
                }
                diagnostics.addAll(rejectedRow(matcher, passedKeyword, stepText, stepType, rows, applies));
            }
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

    /**
     * The values of {@code text} that the parameter types of a definition it nearly matches reject, one problem each:
     * at the value, or, when {@code filled} (an outline row filled {@code text} in), at the step.
     */
    private static List<Diagnostic> invalidArguments(StepMatcher matcher,
                                                     SyntaxToken stepText,
                                                     String text,
                                                     boolean filled,
                                                     Predicate<StepType> applies) {
        List<StepMatcher.NearMiss> nearMisses = matcher.nearMisses(text, filled ? 0 : stepText.offset(), applies);
        return nearMisses.isEmpty() ? List.of()
                : invalidValues(stepText, text, filled, nearMisses.get(0).stepType(), nearMisses.get(0).rejected());
    }

    private static List<Diagnostic> invalidValues(SyntaxToken stepText,
                                                  String text,
                                                  boolean filled,
                                                  StepType stepType,
                                                  List<StepMatcher.Rejected> rejected) {
        List<Diagnostic> invalid = new ArrayList<>(rejected.size());
        for (StepMatcher.Rejected value : rejected) {
            StepProblems.Arguments described = StepProblems.invalidValue(text, stepType, value);
            invalid.add(new Diagnostic(Problem.STEP_ARGUMENT_INVALID, described.texts(),
                    filled ? stepText.offset() : value.text().offset(),
                    filled ? stepText.end() : value.text().end(),
                    List.of(), Problem.STEP_ARGUMENT_INVALID.severity(), described.lists()));
        }
        return invalid;
    }

    private static Diagnostic keywordMismatch(SyntaxToken stepText, StepType stepType, StepKeyword keyword) {
        return new Diagnostic(Problem.STEP_KEYWORD_MISMATCH,
                StepProblems.keywordMismatch(stepText.text(), stepType, keyword),
                stepText.offset(), stepText.end(), List.of());
    }

    private static void recordMatched(SyntaxNode stepNode,
                                      StepMatcher.Match matched,
                                      List<StepMatcher.Span> arguments,
                                      IdentityHashMap<SyntaxNode, StepMatcher.Match> matchesByStep) {
        matchesByStep.put(stepNode, matched);
        for (StepMatcher.Argument arg : matched.arguments()) {
            StepMatcher.Span argText = arg.text();
            if (argText != null && argText.offset() < argText.end()) {
                arguments.add(argText);
            }
        }
    }

    private static List<StepMatcher.Match> disambiguateByArgument(List<StepMatcher.Match> matches,
                                                                    StepType.Argument foundArg) {
        if (matches.size() <= 1) {
            return matches;
        }
        List<StepMatcher.Match> exact = new ArrayList<>();
        List<StepMatcher.Match> compatible = new ArrayList<>();
        for (StepMatcher.Match candidate : matches) {
            if (candidate.stepType().argument() == foundArg) {
                exact.add(candidate);
            }
            if (acceptsArgument(candidate.stepType().argument(), foundArg)) {
                compatible.add(candidate);
            }
        }
        if (foundArg == StepType.Argument.NONE && exact.size() == 1) {
            return exact;
        }
        if (compatible.size() == 1) {
            return compatible;
        }
        return matches;
    }

    /**
     * The definitions of {@code matches} that may run the step: for each of {@code targets}, those applying to it,
     * the narrowed ones of them specializing the others, then the one taking what follows the step. The first target
     * for which more than one is left decides (they are ambiguous); else the one of the first target that has one.
     */
    private static List<StepMatcher.Match> runs(List<StepMatcher.Match> matches,
                                                StepType.Argument foundArg,
                                                List<QueryTarget> targets,
                                                Map<String, @Nullable QueryExpression> filterCache) {
        if (targets.isEmpty()) {
            return disambiguateByArgument(matches, foundArg);
        }
        List<StepMatcher.Match> first = List.of();
        for (QueryTarget target : targets) {
            List<StepMatcher.Match> forTarget = disambiguateByArgument(StepMatcher.specialized(
                    filterMatches(matches, List.of(target), filterCache), stepType -> !stepType.where().isEmpty()),
                    foundArg);
            if (forTarget.size() > 1) {
                return forTarget;
            }
            if (first.isEmpty()) {
                first = forTarget;
            }
        }
        return first;
    }

    /** Whether {@code stepType}'s {@code @Where} takes one of {@code targets}, or it has none. */
    private static boolean appliesTo(StepType stepType,
                                     List<QueryTarget> targets,
                                     Map<String, @Nullable QueryExpression> filterCache) {
        QueryExpression filter = compileFilter(stepType, filterCache);
        return filter == null || matchesAnyTarget(filter, targets);
    }

    private static List<StepMatcher.Match> filterMatches(List<StepMatcher.Match> matches,
                                                         List<QueryTarget> targets,
                                                         Map<String, @Nullable QueryExpression> filterCache) {
        if (matches.isEmpty()) {
            return matches;
        }
        boolean anyFiltered = false;
        for (StepMatcher.Match match : matches) {
            if (!match.stepType().where().isEmpty()) {
                anyFiltered = true;
                break;
            }
        }
        if (!anyFiltered) {
            return matches;
        }
        List<StepMatcher.Match> kept = new ArrayList<>(matches.size());
        for (StepMatcher.Match match : matches) {
            QueryExpression filter = compileFilter(match.stepType(), filterCache);
            if (filter == null || matchesAnyTarget(filter, targets)) {
                kept.add(match);
            }
        }
        return kept;
    }

    private static boolean matchesAnyTarget(QueryExpression filter, List<QueryTarget> targets) {
        if (targets.isEmpty()) {
            return true;
        }
        for (QueryTarget target : targets) {
            if (filter.matches(target)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable QueryExpression compileFilter(StepType stepType,
                                                           Map<String, @Nullable QueryExpression> filterCache) {
        String where = stepType.where();
        if (where.isEmpty()) {
            return null;
        }
        String key = stepType.id();
        if (filterCache.containsKey(key)) {
            return filterCache.get(key);
        }
        QueryExpression parsed;
        try {
            parsed = Queries.parse(where);
        } catch (QuerySyntaxException e) {
            parsed = NON_MATCHING;
        }
        filterCache.put(key, parsed);
        return parsed;
    }

    static Feature buildFeature(SyntaxTree tree, SyntaxNode featureNode) {
        return new Feature("en", false, nameOf(featureNode), "", tagsOf(tree, featureNode),
                null, List.of(), List.of(), List.of(), null, 1, 0);
    }

    static Rule buildRule(SyntaxTree tree, SyntaxNode ruleNode) {
        return new Rule(nameOf(ruleNode), "", tagsOf(tree, ruleNode), null, List.of());
    }

    static List<QueryTarget> scenarioTargets(SyntaxTree tree,
                                                     @Nullable Feature feature,
                                                     @Nullable Rule rule,
                                                     SyntaxNode scenarioNode) {
        if (feature == null) {
            return List.of();
        }
        List<Tag> scenarioTags = tagsOf(tree, scenarioNode);
        String name = nameOf(scenarioNode);
        List<Examples> examples = new ArrayList<>();
        for (SyntaxElement child : scenarioNode.rawChildren()) {
            if (child instanceof SyntaxNode exNode && exNode.kind() == NodeKind.EXAMPLES) {
                examples.add(new Examples(nameOf(exNode), "", tagsOf(tree, exNode),
                        List.of(), List.of(), List.of(), null, 1, 0));
            }
        }
        if (examples.isEmpty()) {
            Scenario scenario = new Scenario(name, "", scenarioTags, List.of(), List.of());
            return List.of(ModelQueryTarget.of(feature, rule, scenario));
        }
        List<QueryTarget> targets = new ArrayList<>(examples.size());
        for (Examples example : examples) {
            Scenario scenario = new Scenario(name, "", scenarioTags, List.of(), List.of(example));
            targets.add(ModelQueryTarget.of(feature, rule, scenario));
        }
        return targets;
    }

    private static List<QueryTarget> backgroundTargets(SyntaxTree tree,
                                                       SyntaxNode containerNode,
                                                       @Nullable Feature feature,
                                                       @Nullable Rule rule) {
        if (feature == null) {
            return List.of();
        }
        List<QueryTarget> targets = new ArrayList<>();
        for (SyntaxElement child : containerNode.rawChildren()) {
            if (child instanceof SyntaxNode inner && inner.kind() == NodeKind.SCENARIO) {
                targets.addAll(scenarioTargets(tree, feature, rule, inner));
            }
        }
        if (containerNode.kind() == NodeKind.FEATURE) {
            for (SyntaxElement child : containerNode.rawChildren()) {
                if (child instanceof SyntaxNode inner && inner.kind() == NodeKind.RULE) {
                    Rule innerRule = buildRule(tree, inner);
                    for (SyntaxElement ruleChild : inner.rawChildren()) {
                        if (ruleChild instanceof SyntaxNode scenNode && scenNode.kind() == NodeKind.SCENARIO) {
                            targets.addAll(scenarioTargets(tree, feature, innerRule, scenNode));
                        }
                    }
                }
            }
        }
        if (targets.isEmpty()) {
            return rule != null
                    ? List.of(ModelQueryTarget.of(feature, rule, EMPTY_SCENARIO))
                    : List.of(ModelQueryTarget.of(feature));
        }
        return targets;
    }

    private static List<Tag> tagsOf(SyntaxTree tree, SyntaxNode node) {
        List<Tag> tags = new ArrayList<>();
        for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                if (TagNodes.hasError(tagNode)) {
                    continue;
                }
                try {
                    tags.add(TagNodes.tag(tree, tagNode));
                } catch (Literals.LiteralException ignored) {
                    // leave malformed literals to syntax errors
                }
            }
        }
        return tags;
    }

    private static String nameOf(SyntaxNode node) {
        SyntaxToken token = node.token(TokenKind.NAME);
        return token != null ? token.text() : "";
    }

    /**
     * How the rows of an outline fill in a step's text: the first filled-in text that matches no definition, or, when
     * each matches one, a definition one matches only under another keyword.
     *
     * @param unmatched    the first filled-in text matching no definition, {@code null} when each matches one
     * @param otherKeyword the definition a filled-in text matches only under another keyword, if any
     */
    private record Expansion(@Nullable String unmatched, @Nullable StepType otherKeyword) {}

    /**
     * How the rows fill in {@code text}; {@code text} itself unmatched when it has no parameters or there are no rows
     * to fill them in.
     */
    private static Expansion unmatchedExpansion(StepMatcher matcher,
                                                @Nullable StepKeyword keyword,
                                                String text,
                                                List<Map<String, String>> rows,
                                                Predicate<StepType> applies) {
        List<OutlineParameter> parameters = OutlineParameter.find(text);
        if (parameters.isEmpty() || rows.isEmpty()) {
            return new Expansion(text, null);
        }
        StepType otherKeyword = null;
        for (Map<String, String> row : rows) {
            String filled = fill(text, parameters, row);
            StepMatcher.Resolution resolution = matcher.resolve(keyword, filled, 0, false, applies);
            if (resolution.matches().isEmpty()) {
                return new Expansion(filled, null);
            }
            if (resolution.otherKeyword() && otherKeyword == null) {
                otherKeyword = resolution.matches().get(0).stepType();
            }
        }
        return new Expansion(null, otherKeyword);
    }

    /**
     * The values {@code stepType}'s parameter types reject in the first row that fills them into {@code stepText}, and
     * so leaves the step matching no definition; none when each row's step matches one. Only a row whose values the
     * matched definition rejects is matched against the others.
     */
    private static List<Diagnostic> rejectedRow(StepMatcher matcher,
                                                @Nullable StepKeyword keyword,
                                                SyntaxToken stepText,
                                                StepType stepType,
                                                List<Map<String, String>> rows,
                                                Predicate<StepType> applies) {
        List<OutlineParameter> parameters = OutlineParameter.find(stepText.text());
        if (parameters.isEmpty()) {
            return List.of();
        }
        for (Map<String, String> row : rows) {
            String filled = fill(stepText.text(), parameters, row);
            List<StepMatcher.Rejected> rejected = matcher.rejected(stepType, filled, 0);
            if (!rejected.isEmpty() && matcher.resolve(keyword, filled, 0, false, applies).matches().isEmpty()) {
                return invalidValues(stepText, filled, true, stepType, rejected);
            }
        }
        return List.of();
    }

    /** {@code text} with the {@code <parameters>} the row has a value for filled in. */
    private static String fill(String text, List<OutlineParameter> parameters, Map<String, String> row) {
        StringBuilder expanded = new StringBuilder(text.length());
        int at = 0;
        for (OutlineParameter parameter : parameters) {
            String value = row.get(parameter.name());
            if (value != null) {
                expanded.append(text, at, parameter.offset()).append(value);
                at = parameter.end();
            }
        }
        return expanded.append(text, at, text.length()).toString();
    }

    /** The rows of the Examples of {@code outline}, each a map of its table's column names to its cells. */
    private static List<Map<String, String>> exampleRows(SyntaxTree tree, SyntaxNode outline) {
        List<Map<String, String>> rows = new ArrayList<>();
        for (SyntaxElement child : outline.rawChildren()) {
            SyntaxNode table = child instanceof SyntaxNode examples && examples.kind() == NodeKind.EXAMPLES
                    ? examples.node(NodeKind.DATA_TABLE) : null;
            if (table == null) {
                continue;
            }
            List<String> header = null;
            for (SyntaxElement element : table.rawChildren()) {
                if (!(element instanceof SyntaxNode row) || row.kind() != NodeKind.ROW) {
                    continue;
                }
                List<String> cells = TableCells.of(tree, row);
                if (header == null) {
                    header = cells;
                    continue;
                }
                Map<String, String> values = new HashMap<>();
                for (int i = 0; i < Math.min(header.size(), cells.size()); i++) {
                    values.putIfAbsent(header.get(i), cells.get(i));
                }
                rows.add(values);
            }
        }
        return rows;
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
