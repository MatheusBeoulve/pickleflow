package io.pickleflow.editor.intellij.gherkin;

import io.pickleflow.gherkin.syntax.InlayHints;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A scenario's tags: its own, and those it inherits from its Feature and any Rule, as
 * {@link InlayHints#inheritedTags(SyntaxTree)} has them, each with where it is declared.
 *
 * @param scenario  the scenario
 * @param name      its header, such as {@code Scenario: Pay}
 * @param own       its own tags, in order
 * @param inherited the tags it inherits, in order
 */
record ScenarioTags(@NotNull SyntaxNode scenario, @NotNull String name, @NotNull List<String> own,
                    @NotNull List<Inherited> inherited) {

    /**
     * A tag a scenario inherits.
     *
     * @param tag         such as {@code @smoke}
     * @param from        where it comes from: {@code Feature 'Store'} or {@code Rule 'Cart'}
     * @param declaration where that Feature or Rule declares it, or -1
     */
    record Inherited(@NotNull String tag, @NotNull String from, int declaration) {}

    /**
     * @param tree   a syntax tree
     * @param offset an offset on a scenario's header line, from its keyword to the end of its name
     * @return that scenario's tags, if the offset is on such a header
     */
    static Optional<ScenarioTags> at(@NotNull SyntaxTree tree, int offset) {
        List<SyntaxNode> path = new ArrayList<>();
        SyntaxNode scenario = null;
        for (SyntaxNode node : tree.nodesAt(offset)) {
            if (node.kind() == NodeKind.FEATURE || node.kind() == NodeKind.RULE) {
                path.add(node);
            } else if (node.kind() == NodeKind.SCENARIO) {
                scenario = node;
                break;
            }
        }
        if (scenario == null) {
            return Optional.empty();
        }
        SyntaxToken keyword = scenario.keyword();
        int headerEnd = headerEnd(scenario);
        if (keyword == null || offset < keyword.offset() || offset > headerEnd) {
            return Optional.empty();
        }
        List<Inherited> inherited = new ArrayList<>();
        for (InlayHints.Hint hint : InlayHints.inheritedTags(tree)) {
            if (hint.offset() == headerEnd) {
                inherited.add(inherited(path, hint));
            }
        }
        SyntaxToken name = scenario.token(TokenKind.NAME);
        String header = keyword.text().strip() + ":" + (name == null ? "" : " " + name.text().strip());
        return Optional.of(new ScenarioTags(scenario, header, tags(scenario), List.copyOf(inherited)));
    }

    /**
     * @return where the scenario's header starts: its keyword
     */
    int headerOffset() {
        SyntaxToken keyword = scenario.keyword();
        return keyword != null ? keyword.offset() : scenario.offset();
    }

    /**
     * @return where the scenario's header ends: after its name, or its colon when it has none
     */
    int headerEnd() {
        return headerEnd(scenario);
    }

    /**
     * @return the inherited tags, such as {@code @smoke @cart}, or an empty string
     */
    @NotNull String inheritedText() {
        List<String> tags = new ArrayList<>(inherited.size());
        for (Inherited tag : inherited) {
            tags.add(tag.tag());
        }
        return String.join(" ", tags);
    }

    private static Inherited inherited(List<SyntaxNode> path, InlayHints.Hint hint) {
        NodeKind kind = hint.tooltip().endsWith("Rule") ? NodeKind.RULE : NodeKind.FEATURE;
        SyntaxNode source = null;
        for (SyntaxNode node : path) {
            if (node.kind() == kind) {
                source = node;
            }
        }
        String from = kind == NodeKind.RULE ? "Rule" : "Feature";
        if (source == null) {
            return new Inherited(hint.label(), from, -1);
        }
        SyntaxToken name = source.token(TokenKind.NAME);
        if (name != null && !name.text().isBlank()) {
            from += " '" + name.text().strip() + "'";
        }
        return new Inherited(hint.label(), from, declaration(source, hint.label()));
    }

    private static List<String> tags(SyntaxNode owner) {
        List<String> tags = new ArrayList<>();
        for (SyntaxNode block : owner.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                SyntaxToken token = tag.token(TokenKind.TAG);
                if (token != null) {
                    tags.add(token.text());
                }
            }
        }
        return List.copyOf(tags);
    }

    private static int declaration(SyntaxNode owner, String label) {
        for (SyntaxNode block : owner.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                SyntaxToken token = tag.token(TokenKind.TAG);
                if (token != null && token.text().equalsIgnoreCase(label)) {
                    return token.offset();
                }
            }
        }
        return -1;
    }

    /** Where the scenario's header ends, as {@link InlayHints} anchors its inherited tags. */
    private static int headerEnd(SyntaxNode scenario) {
        @Nullable SyntaxToken name = scenario.token(TokenKind.NAME);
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
