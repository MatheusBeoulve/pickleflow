package io.pickleflow.editor.intellij.gherkin;

import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.QuerySelections;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which hooks wrap which features, rules and scenarios of one analyzed feature file, read both ways: the hooks of a
 * node, for its gutter and hover, and the nodes of a hook, for the hook's declaration. Worked out once, on first use,
 * for every hook at once, each hook's query parsed once; kept with the analysis it is of.
 */
public final class ExtendedGherkinHooks {

    /** What the hooks wrap: each hook's nodes, in text order, and each node's hooks, outermost first. */
    private record Wrapping(Map<GherkinHook, List<SyntaxNode>> byHook,
                            IdentityHashMap<SyntaxNode, List<GherkinHook>> byNode) {}

    private final SyntaxTree tree;
    private final List<GherkinHook> hooks;
    private volatile @Nullable Wrapping wrapping;

    ExtendedGherkinHooks(@NotNull SyntaxTree tree, @NotNull GherkinGlueSnapshot glue) {
        this.tree = tree;
        this.hooks = glue.hooks();
    }

    /** @return the kind of node {@code wraps} names */
    static @NotNull NodeKind kind(@NotNull GherkinHook.Wraps wraps) {
        return switch (wraps) {
            case FEATURE -> NodeKind.FEATURE;
            case RULE -> NodeKind.RULE;
            case SCENARIO -> NodeKind.SCENARIO;
        };
    }

    /** @return the hooks wrapping {@code node}, outermost first */
    public @NotNull List<GherkinHook> wrapping(@NotNull SyntaxNode node) {
        return wrapping().byNode().getOrDefault(node, List.of());
    }

    /** @return the nodes {@code hook} wraps, in text order */
    public @NotNull List<SyntaxNode> wrapped(@NotNull GherkinHook hook) {
        return wrapping().byHook().getOrDefault(hook, List.of());
    }

    private Wrapping wrapping() {
        Wrapping current = wrapping;
        if (current == null) {
            // two threads may both work it out; either result is the same
            current = compute();
            wrapping = current;
        }
        return current;
    }

    private Wrapping compute() {
        Map<GherkinHook, List<SyntaxNode>> byHook = new LinkedHashMap<>();
        IdentityHashMap<SyntaxNode, List<GherkinHook>> byNode = new IdentityHashMap<>();
        for (GherkinHook hook : hooks) {
            List<SyntaxNode> nodes = QuerySelections.selected(tree, kind(hook.wraps()), hook.where());
            byHook.put(hook, List.copyOf(nodes));
            for (SyntaxNode node : nodes) {
                byNode.computeIfAbsent(node, unused -> new ArrayList<>()).add(hook);
            }
        }
        Comparator<GherkinHook> outermostFirst =
                Comparator.comparingInt(GherkinHook::order).thenComparing(GherkinHook::label);
        byNode.replaceAll((node, wrappingIt) -> wrappingIt.stream().sorted(outermostFirst).toList());
        return new Wrapping(byHook, byNode);
    }
}
