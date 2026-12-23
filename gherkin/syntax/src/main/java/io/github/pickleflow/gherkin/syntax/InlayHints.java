package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepMatcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Portable editor inlay hints computed from a {@link GherkinLanguage} and {@link SyntaxTree}:
 * matched step argument parameter names and tags inherited from enclosing Features or Rules.
 *
 * @since 0.1.0
 */
public final class InlayHints {

    /** What kind of information an inlay hint shows. */
    public enum Kind {
        /** Parameter name shown before a matched step argument. */
        STEP_PARAMETER,
        /** Tag inherited by a scenario from its enclosing Feature or Rule. */
        INHERITED_TAG
    }

    /**
     * One inline hint anchored at a UTF-16 offset in the document.
     *
     * @param kind    hint category
     * @param offset  0-based UTF-16 anchor offset in the document
     * @param label   short label rendered inline
     * @param tooltip longer explanation shown on hover
     */
    public record Hint(Kind kind, int offset, String label, String tooltip) {

        /**
         * @throws NullPointerException     if any component is {@code null}
         * @throws IllegalArgumentException if {@code offset < 0}
         */
        public Hint {
            Objects.requireNonNull(kind, "kind");
            if (offset < 0) {
                throw new IllegalArgumentException("offset must be >= 0: " + offset);
            }
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(tooltip, "tooltip");
        }
    }

    private InlayHints() {}

    /**
     * Computes inlay hints for matched step arguments and inherited tags across {@code tree}.
     *
     * @param language the language providing step definitions
     * @param tree     a parsed syntax tree
     * @return hints in document offset order
     */
    public static List<Hint> of(GherkinLanguage language, SyntaxTree tree) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        List<Hint> hints = new ArrayList<>();
        collectStepParameterHints(language.stepAnalysis(tree), hints);
        collectInheritedTagHints(tree.root(), List.of(), hints);
        hints.sort(Comparator.comparingInt(Hint::offset).thenComparing(Hint::kind));
        return List.copyOf(hints);
    }

    /**
     * The {@link Kind#INHERITED_TAG} hints of {@code tree} alone, which need no step definitions: each tag a scenario
     * inherits from its Feature or Rule and does not repeat, at the end of the scenario's header, its tooltip naming
     * where the tag comes from ({@code Inherited from Feature} or {@code Inherited from Rule}).
     *
     * @param tree a parsed syntax tree
     * @return hints in document offset order
     */
    public static List<Hint> inheritedTags(SyntaxTree tree) {
        Objects.requireNonNull(tree, "tree");
        List<Hint> hints = new ArrayList<>();
        collectInheritedTagHints(tree.root(), List.of(), hints);
        hints.sort(Comparator.comparingInt(Hint::offset));
        return List.copyOf(hints);
    }

    private static void collectStepParameterHints(StepAnalysis stepAnalysis, List<Hint> hints) {
        for (StepMatcher.Match match : stepAnalysis.matchesByStep().values()) {
            for (StepMatcher.Argument arg : match.arguments()) {
                StepMatcher.Span text = arg.text();
                if (!arg.matched() || text == null || arg.name().isBlank()) {
                    continue;
                }
                String tooltip = arg.type().isBlank()
                        ? match.stepType().pattern()
                        : arg.type() + " — " + match.stepType().pattern();
                hints.add(new Hint(Kind.STEP_PARAMETER, text.offset(), arg.name() + ":", tooltip));
            }
        }
    }

    private record TagEntry(String name, String display, String source) {}

    private static void collectInheritedTagHints(SyntaxNode node, List<TagEntry> inherited, List<Hint> hints) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FILE -> collectInheritedTagHints(inner, inherited, hints);
                case FEATURE -> {
                    List<TagEntry> featureTags = readTags(inner, "Feature");
                    collectInheritedTagHints(inner, featureTags, hints);
                }
                case RULE -> {
                    List<TagEntry> ruleTags = new ArrayList<>(inherited);
                    ruleTags.addAll(readTags(inner, "Rule"));
                    collectInheritedTagHints(inner, ruleTags, hints);
                }
                case SCENARIO -> {
                    int anchor = scenarioHeaderEnd(inner);
                    if (anchor >= 0 && !inherited.isEmpty()) {
                        Set<String> direct = new HashSet<>();
                        for (TagEntry own : readTags(inner, "Scenario")) {
                            direct.add(own.name().toLowerCase(Locale.ROOT));
                        }
                        Set<String> emitted = new HashSet<>();
                        for (TagEntry parentTag : inherited) {
                            String key = parentTag.name().toLowerCase(Locale.ROOT);
                            if (!direct.contains(key) && emitted.add(key)) {
                                hints.add(new Hint(Kind.INHERITED_TAG, anchor, parentTag.display(),
                                        "Inherited from " + parentTag.source()));
                            }
                        }
                    }
                }
                default -> {
                    // no inherited tag targets below scenario
                }
            }
        }
    }

    private static List<TagEntry> readTags(SyntaxNode owner, String source) {
        List<TagEntry> result = new ArrayList<>();
        for (SyntaxNode block : owner.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                SyntaxToken token = tagNode.token(TokenKind.TAG);
                if (token == null || token.text().length() < 2) {
                    continue;
                }
                String raw = token.text();
                result.add(new TagEntry(raw.substring(1), raw, source));
            }
        }
        return result;
    }

    private static int scenarioHeaderEnd(SyntaxNode scenario) {
        SyntaxToken name = scenario.token(TokenKind.NAME);
        if (name != null) {
            return name.end();
        }
        SyntaxToken colon = scenario.token(TokenKind.COLON);
        if (colon != null) {
            return colon.end();
        }
        SyntaxToken keyword = scenario.keyword();
        return keyword != null ? keyword.end() : -1;
    }
}
