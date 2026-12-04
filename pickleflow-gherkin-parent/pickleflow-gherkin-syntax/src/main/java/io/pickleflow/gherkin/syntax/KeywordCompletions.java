package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.syntax.Completions.Item;
import io.pickleflow.gherkin.syntax.Completions.Kind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Completions of the active dialect's keywords, ranked by where the cursor is. */
final class KeywordCompletions {

    private KeywordCompletions() {}

    private enum Scope { BEFORE_FEATURE, IN_CONTAINER, IN_STEPS }

    static List<Item> completeKeywords(GherkinLanguage language, SyntaxTree tree, String text,
                                                 int lineStart, int cursor) {
        int prefixStart = Completions.skipHorizontalSpace(text, lineStart, cursor);
        String typed = text.substring(prefixStart, cursor);
        if (containsDisallowedKeywordChar(typed)) {
            return List.of();
        }
        if (insideNonKeywordBlock(tree, prefixStart, cursor)) {
            return List.of();
        }

        GherkinDialect dialect = activeDialectAt(language, tree, cursor);
        Scope scope = detectScope(tree, cursor);
        StepKeyword previousStep = scope == Scope.IN_STEPS ? previousStepKeyword(tree, lineStart) : null;
        boolean inOutline = scope == Scope.IN_STEPS && isInOutlineBefore(tree, lineStart);

        String lowerTyped = typed.toLowerCase(Locale.ROOT);
        List<KeywordCandidate> candidates = collectCandidates(dialect);
        candidates.sort((a, b) -> {
            int rankCmp = Integer.compare(rankKeyword(a.role, scope, previousStep, inOutline),
                    rankKeyword(b.role, scope, previousStep, inOutline));
            return rankCmp != 0 ? rankCmp : Integer.compare(a.order, b.order);
        });

        Set<String> seenLabels = new HashSet<>();
        List<Item> items = new ArrayList<>();
        for (KeywordCandidate candidate : candidates) {
            if (!seenLabels.add(candidate.label)) {
                continue;
            }
            if (lowerTyped.isEmpty() || candidate.label.toLowerCase(Locale.ROOT).startsWith(lowerTyped)) {
                items.add(new Item(
                        Kind.KEYWORD,
                        candidate.label,
                        candidate.insertText,
                        dialect.name() + " " + candidate.detail,
                        candidate.documentation,
                        false,
                        prefixStart,
                        cursor));
            }
        }
        return items;
    }

    private static boolean containsDisallowedKeywordChar(String typed) {
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == ':' || c == '|' || c == '@' || c == '#' || c == '"' || c == '`' || c == '(' || c == '<') {
                return true;
            }
        }
        return false;
    }

    private static boolean insideNonKeywordBlock(SyntaxTree tree, int prefixStart, int cursor) {
        if (tree.text().isEmpty()) {
            return false;
        }
        int probe = Math.min(prefixStart, tree.text().length() - 1);
        for (SyntaxNode node : tree.nodesAt(probe)) {
            NodeKind kind = node.kind();
            if (kind == NodeKind.DOC_STRING || kind == NodeKind.DATA_TABLE || kind == NodeKind.TAGS) {
                return true;
            }
            if (kind == NodeKind.STEP) {
                SyntaxToken kw = node.keyword();
                if (kw != null && kw.end() < cursor) {
                    return true;
                }
            }
        }
        if (cursor > prefixStart) {
            SyntaxToken before = tree.tokenAt(cursor - 1);
            if (before != null && before.kind() == TokenKind.STEP_TEXT) {
                return true;
            }
        }
        return false;
    }

    private static GherkinDialect activeDialectAt(GherkinLanguage language, SyntaxTree tree, int cursor) {
        SyntaxNode activeFeature = null;
        for (SyntaxNode feature : tree.root().nodes(NodeKind.FEATURE)) {
            if (feature.offset() <= cursor) {
                activeFeature = feature;
            } else {
                break;
            }
        }
        int directiveAfter = activeFeature != null && cursor > activeFeature.end() ? activeFeature.end() : 0;
        if (activeFeature != null && cursor <= activeFeature.end()) {
            return tree.dialect(activeFeature);
        }
        GherkinDialect fromDirective = null;
        for (SyntaxElement child : tree.root().rawChildren()) {
            if (child.offset() >= cursor) {
                break;
            }
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE
                    && token.offset() >= directiveAfter) {
                String lang = Directives.language(token.text());
                if (lang != null) {
                    Optional<GherkinDialect> found = language.dialects().find(lang);
                    if (found.isPresent()) {
                        fromDirective = found.get();
                    }
                }
            }
        }
        if (fromDirective != null) {
            return fromDirective;
        }
        if (activeFeature != null) {
            return tree.dialect(activeFeature);
        }
        return language.dialects().find("en").orElse(GherkinDialect.ENGLISH);
    }

    private static Scope detectScope(SyntaxTree tree, int cursor) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, cursor);
        if (feature == null) {
            return Scope.BEFORE_FEATURE;
        }
        SyntaxToken featureKw = feature.keyword();
        if (featureKw != null && cursor <= featureKw.end()) {
            return Scope.BEFORE_FEATURE;
        }
        if (cursor > feature.end() && hasDirectiveBetween(tree.root(), feature.end(), cursor)) {
            return Scope.BEFORE_FEATURE;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, cursor);
        SyntaxNode container = rule != null ? rule : feature;
        SyntaxNode background = lastNodeStartingBefore(container, NodeKind.BACKGROUND, cursor);
        SyntaxNode scenario = lastNodeStartingBefore(container, NodeKind.SCENARIO, cursor);
        SyntaxNode stepHolder = latestOf(background, scenario);
        if (stepHolder == null) {
            return Scope.IN_CONTAINER;
        }
        SyntaxToken holderKw = stepHolder.keyword();
        if (holderKw != null && cursor <= holderKw.end()) {
            return Scope.IN_CONTAINER;
        }
        return Scope.IN_STEPS;
    }

    static @Nullable StepKeyword previousStepKeyword(SyntaxTree tree, int beforeOffset) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, beforeOffset);
        if (feature == null) {
            return null;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, beforeOffset);
        SyntaxNode container = rule != null ? rule : feature;
        SyntaxNode stepHolder = latestOf(
                lastNodeStartingBefore(container, NodeKind.BACKGROUND, beforeOffset),
                lastNodeStartingBefore(container, NodeKind.SCENARIO, beforeOffset));
        if (stepHolder == null) {
            return null;
        }
        List<SyntaxNode> steps = stepHolder.nodes(NodeKind.STEP);
        for (int i = steps.size() - 1; i >= 0; i--) {
            SyntaxNode step = steps.get(i);
            if (step.offset() < beforeOffset) {
                SyntaxToken kw = step.keyword();
                StepKeyword parsed = kw != null ? kw.kind().stepKeyword() : null;
                if (parsed == StepKeyword.GIVEN || parsed == StepKeyword.WHEN || parsed == StepKeyword.THEN) {
                    return parsed;
                }
            }
        }
        for (int i = steps.size() - 1; i >= 0; i--) {
            SyntaxNode step = steps.get(i);
            if (step.offset() < beforeOffset) {
                SyntaxToken kw = step.keyword();
                return kw != null ? kw.kind().stepKeyword() : null;
            }
        }
        return null;
    }

    private static boolean isInOutlineBefore(SyntaxTree tree, int beforeOffset) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, beforeOffset);
        if (feature == null) {
            return false;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, beforeOffset);
        SyntaxNode scenario = lastNodeStartingBefore(rule != null ? rule : feature, NodeKind.SCENARIO, beforeOffset);
        return scenario != null && ScenarioOutlines.isOutline(scenario);
    }

    private static boolean hasDirectiveBetween(SyntaxNode root, int from, int to) {
        for (SyntaxElement child : root.rawChildren()) {
            if (child.offset() >= to) {
                break;
            }
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE && token.offset() >= from) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable SyntaxNode lastNodeStartingBefore(SyntaxNode parent, NodeKind kind, int cursor) {
        SyntaxNode found = null;
        for (SyntaxNode child : parent.nodes(kind)) {
            if (child.offset() < cursor) {
                found = child;
            } else {
                break;
            }
        }
        return found;
    }

    private static @Nullable SyntaxNode latestOf(@Nullable SyntaxNode a, @Nullable SyntaxNode b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.offset() >= b.offset() ? a : b;
    }

    private enum KeywordRole {
        FEATURE, RULE, BACKGROUND, SCENARIO, SCENARIO_OUTLINE, EXAMPLES,
        GIVEN, WHEN, THEN, AND, BUT
    }

    private record KeywordCandidate(KeywordRole role, int order, String label, String insertText,
                                    String detail, String documentation) {}

    private static List<KeywordCandidate> collectCandidates(GherkinDialect dialect) {
        List<KeywordCandidate> list = new ArrayList<>();
        int[] order = {0};
        addHeaderKeywords(list, order, KeywordRole.FEATURE, dialect.featureKeywords(),
                "Feature", "High-level description of a software feature.");
        addHeaderKeywords(list, order, KeywordRole.RULE, dialect.ruleKeywords(),
                "Rule", "Groups scenarios belonging to a business rule.");
        addHeaderKeywords(list, order, KeywordRole.BACKGROUND, dialect.backgroundKeywords(),
                "Background", "Shared prerequisite steps run before each scenario.");
        addHeaderKeywords(list, order, KeywordRole.SCENARIO, dialect.scenarioKeywords(),
                "Scenario", "Concrete behavior example.");
        addHeaderKeywords(list, order, KeywordRole.SCENARIO_OUTLINE, dialect.scenarioOutlineKeywords(),
                "Scenario Outline", "Parameterized scenario template with Examples.");
        addHeaderKeywords(list, order, KeywordRole.EXAMPLES, dialect.examplesKeywords(),
                "Examples", "Parameter table rows for a Scenario Outline.");
        addStepKeywords(list, order, KeywordRole.GIVEN, dialect.givenKeywords(),
                "Given step", "Describes initial precondition context.");
        addStepKeywords(list, order, KeywordRole.WHEN, dialect.whenKeywords(),
                "When step", "Describes an event or action.");
        addStepKeywords(list, order, KeywordRole.THEN, dialect.thenKeywords(),
                "Then step", "Describes an expected outcome.");
        addStepKeywords(list, order, KeywordRole.AND, dialect.andKeywords(),
                "And step", "Continues the preceding step keyword.");
        addStepKeywords(list, order, KeywordRole.BUT, dialect.butKeywords(),
                "But step", "Continues the preceding step keyword with contrast.");
        return list;
    }

    private static void addHeaderKeywords(List<KeywordCandidate> list, int[] order, KeywordRole role,
                                          List<String> keywords, String detail, String doc) {
        for (String kw : keywords) {
            list.add(new KeywordCandidate(role, order[0]++, kw + ":", kw + ": ", detail, doc));
        }
    }

    private static void addStepKeywords(List<KeywordCandidate> list, int[] order, KeywordRole role,
                                        List<String> keywords, String detail, String doc) {
        for (String kw : keywords) {
            String trimmed = kw.strip();
            if (!trimmed.isEmpty() && !"*".equals(trimmed)) {
                list.add(new KeywordCandidate(role, order[0]++, trimmed, trimmed + " ", detail, doc));
            }
        }
    }

    private static int rankKeyword(KeywordRole role, Scope scope, @Nullable StepKeyword previousStep,
                                   boolean inOutline) {
        if (scope == Scope.BEFORE_FEATURE) {
            return switch (role) {
                case FEATURE -> 1;
                case SCENARIO -> 2;
                case RULE -> 3;
                case BACKGROUND -> 4;
                case SCENARIO_OUTLINE -> 5;
                default -> fallbackRank(role);
            };
        }
        if (scope == Scope.IN_CONTAINER) {
            return switch (role) {
                case BACKGROUND -> 1;
                case SCENARIO -> 2;
                case SCENARIO_OUTLINE -> 3;
                case RULE -> 4;
                case EXAMPLES -> 5;
                case GIVEN -> 6;
                case WHEN -> 7;
                case THEN -> 8;
                case AND -> 9;
                case BUT -> 10;
                case FEATURE -> 11;
            };
        }
        if (previousStep == StepKeyword.GIVEN) {
            return switch (role) {
                case WHEN -> 1;
                case AND -> 2;
                case THEN -> 3;
                case BUT -> 4;
                case GIVEN -> 5;
                case EXAMPLES -> inOutline ? 6 : 9;
                case SCENARIO -> 7;
                case SCENARIO_OUTLINE -> 8;
                default -> fallbackRank(role);
            };
        }
        if (previousStep == StepKeyword.WHEN) {
            return switch (role) {
                case THEN -> 1;
                case AND -> 2;
                case BUT -> 3;
                case WHEN -> 4;
                case GIVEN -> 5;
                case EXAMPLES -> inOutline ? 6 : 9;
                case SCENARIO -> 7;
                case SCENARIO_OUTLINE -> 8;
                default -> fallbackRank(role);
            };
        }
        if (previousStep == StepKeyword.THEN) {
            return switch (role) {
                case AND -> 1;
                case BUT -> 2;
                case THEN -> 3;
                case EXAMPLES -> inOutline ? 4 : 9;
                case SCENARIO -> 5;
                case SCENARIO_OUTLINE -> 6;
                case WHEN -> 7;
                case GIVEN -> 8;
                default -> fallbackRank(role);
            };
        }
        return switch (role) {
            case GIVEN -> 1;
            case WHEN -> 2;
            case THEN -> 3;
            case AND -> 4;
            case BUT -> 5;
            case EXAMPLES -> inOutline ? 6 : 10;
            case SCENARIO -> 7;
            case SCENARIO_OUTLINE -> 8;
            case RULE -> 9;
            case BACKGROUND -> 11;
            case FEATURE -> 12;
        };
    }

    private static int fallbackRank(KeywordRole role) {
        return switch (role) {
            case FEATURE -> 10;
            case RULE -> 11;
            case BACKGROUND -> 12;
            case SCENARIO -> 13;
            case SCENARIO_OUTLINE -> 14;
            case EXAMPLES -> 15;
            case GIVEN -> 16;
            case WHEN -> 17;
            case THEN -> 18;
            case AND -> 19;
            case BUT -> 20;
        };
    }
}
