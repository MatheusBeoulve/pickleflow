package io.pickleflow.editor.intellij.gherkin;

import io.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.QuerySelections;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which hooks wrap which features, rules and scenarios of one analyzed feature file, read both ways: the hooks of a
 * node, for its hover, and the nodes of a hook, for the hook's declaration; and which configurers configure each
 * node, which a run applies inside the node's lifetime before its hooks. Worked out once, on first use, for every
 * hook or configurer at once, each one's query parsed once; kept with the analysis it is of.
 *
 * <p>Both are ordered as a run orders them: by their {@code order}, outermost first, and among equal orders as the
 * glue lists them. A configurer bound by a tag comes, at equal order, before one bound by a query, and those bound by
 * tags as the node's tags are written.</p>
 */
public final class ExtendedGherkinHooks {

    /** What the hooks wrap: each hook's nodes, in text order, and each node's hooks, outermost first. */
    private record Wrapping(Map<GherkinHook, List<SyntaxNode>> byHook,
                            IdentityHashMap<SyntaxNode, List<GherkinHook>> byNode) {}

    private static final Comparator<GherkinHook> HOOKS_OUTERMOST_FIRST = Comparator.comparingInt(GherkinHook::order);
    private static final Comparator<GherkinConfigurer> CONFIGURERS_OUTERMOST_FIRST =
            Comparator.comparingInt(GherkinConfigurer::order);

    private final GherkinLanguage language;
    private final SyntaxTree tree;
    private final List<GherkinHook> hooks;
    private final List<GherkinConfigurer> configurers;
    private volatile @Nullable Wrapping wrapping;
    private volatile @Nullable Configuring configuring;

    /** What the configurers configure: each node's configurers, outermost first, and each configurer's nodes. */
    private record Configuring(Map<SyntaxNode, List<GherkinConfigurer>> byNode,
                               Map<GherkinConfigurer, List<SyntaxNode>> byConfigurer) {}

    ExtendedGherkinHooks(@NotNull GherkinLanguage language, @NotNull SyntaxTree tree,
                         @NotNull GherkinGlueSnapshot glue) {
        this.language = language;
        this.tree = tree;
        this.hooks = glue.hooks();
        this.configurers = glue.configurers();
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

    /** @return the configurers configuring each run of {@code node}, outermost first */
    public @NotNull List<GherkinConfigurer> configuring(@NotNull SyntaxNode node) {
        return configuringAll().byNode().getOrDefault(node, List.of());
    }

    /** @return the nodes {@code configurer} configures, in text order */
    public @NotNull List<SyntaxNode> configured(@NotNull GherkinConfigurer configurer) {
        return configuringAll().byConfigurer().getOrDefault(configurer, List.of());
    }

    private Configuring configuringAll() {
        Configuring current = configuring;
        if (current == null) {
            // two threads may both work it out; either result is the same
            current = computeConfiguring();
            configuring = current;
        }
        return current;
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
        // a stable sort: equal orders stay as the glue lists them, as a run keeps them
        byNode.replaceAll((node, wrappingIt) -> wrappingIt.stream().sorted(HOOKS_OUTERMOST_FIRST).toList());
        return new Wrapping(byHook, byNode);
    }

    private Configuring computeConfiguring() {
        if (configurers.isEmpty()) {
            return new Configuring(Map.of(), Map.of());
        }
        Map<String, List<GherkinConfigurer>> byTagType = new LinkedHashMap<>();
        List<GherkinConfigurer> byQuery = new ArrayList<>();
        for (GherkinConfigurer configurer : configurers) {
            if (configurer.tagTypeId() != null) {
                byTagType.computeIfAbsent(configurer.tagTypeId(), unused -> new ArrayList<>()).add(configurer);
            } else {
                byQuery.add(configurer);
            }
        }
        Map<String, Map<NodeKind, Set<SyntaxNode>>> selections = new LinkedHashMap<>();
        IdentityHashMap<SyntaxNode, List<GherkinConfigurer>> byNode = new IdentityHashMap<>();
        for (NodeKind kind : List.of(NodeKind.FEATURE, NodeKind.RULE, NodeKind.SCENARIO)) {
            for (SyntaxNode node : QuerySelections.selected(tree, kind, "")) {
                List<GherkinConfigurer> found = new ArrayList<>();
                if (!byTagType.isEmpty()) {
                    for (GherkinConfigurer configurer : tagBound(node, byTagType)) {
                        if (selected(selections, configurer.where(), kind).contains(node)) {
                            found.add(configurer);
                        }
                    }
                }
                if (kind == NodeKind.SCENARIO) {
                    for (GherkinConfigurer configurer : byQuery) {
                        if (selected(selections, configurer.where(), kind).contains(node)) {
                            found.add(configurer);
                        }
                    }
                }
                if (!found.isEmpty()) {
                    found.sort(CONFIGURERS_OUTERMOST_FIRST);
                    byNode.put(node, List.copyOf(found));
                }
            }
        }
        Map<GherkinConfigurer, List<SyntaxNode>> byConfigurer = new LinkedHashMap<>();
        byNode.forEach((node, found) -> found.forEach(configurer ->
                byConfigurer.computeIfAbsent(configurer, unused -> new ArrayList<>()).add(node)));
        byConfigurer.replaceAll((configurer, nodes) ->
                nodes.stream().sorted(Comparator.comparingInt(SyntaxNode::offset)).toList());
        return new Configuring(byNode, byConfigurer);
    }

    /**
     * The configurers the tags of {@code node} bind, as its tags are written: its own, and for an outline those of
     * each row, which are its own and its Examples', each configurer once.
     */
    private List<GherkinConfigurer> tagBound(SyntaxNode node, Map<String, List<GherkinConfigurer>> byTagType) {
        List<SyntaxToken> own = FeatureDocContext.tags(node);
        List<SyntaxNode> examples = node.kind() == NodeKind.SCENARIO ? node.nodes(NodeKind.EXAMPLES) : List.of();
        if (examples.isEmpty()) {
            return bound(own, byTagType);
        }
        Set<GherkinConfigurer> found = new LinkedHashSet<>();
        for (SyntaxNode table : examples) {
            List<SyntaxToken> rowTags = new ArrayList<>(own);
            rowTags.addAll(FeatureDocContext.tags(table));
            found.addAll(bound(rowTags, byTagType));
        }
        return List.copyOf(found);
    }

    private List<GherkinConfigurer> bound(List<SyntaxToken> tags, Map<String, List<GherkinConfigurer>> byTagType) {
        List<GherkinConfigurer> found = new ArrayList<>();
        for (SyntaxToken tag : tags) {
            Optional<TagType> type = language.tagType(tag.text());
            if (type.isPresent()) {
                found.addAll(byTagType.getOrDefault(type.get().id(), List.of()));
            }
        }
        return found;
    }

    /** The nodes of {@code kind} that {@code where} selects, worked out once for each expression and kind. */
    private Set<SyntaxNode> selected(Map<String, Map<NodeKind, Set<SyntaxNode>>> selections, String where,
                                     NodeKind kind) {
        return selections.computeIfAbsent(where, unused -> new LinkedHashMap<>())
                .computeIfAbsent(kind, unused -> {
                    Set<SyntaxNode> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
                    nodes.addAll(QuerySelections.selected(tree, kind, where));
                    return nodes;
                });
    }
}
