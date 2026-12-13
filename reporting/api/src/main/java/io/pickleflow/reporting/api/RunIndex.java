package io.pickleflow.reporting.api;

import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Lightweight, immutable parent and name index of an execution tree for streaming reporters.
 *
 * <p>Safe for concurrent reads once constructed via {@link #of(Node)} or {@link #of(Node, Resolver)}.</p>
 */
public final class RunIndex {

    private final IdentityHashMap<Node, Node> parents;
    private final @Nullable Resolver resolver;

    private RunIndex(IdentityHashMap<Node, Node> parents, @Nullable Resolver resolver) {
        this.parents = parents;
        this.resolver = resolver;
    }

    /**
     * Indexes the tree rooted at {@code root} without placeholder resolution.
     *
     * @param root tree root node (typically the {@link Descriptor.Kind#RUN} node)
     * @return immutable index
     */
    public static RunIndex of(Node root) {
        return of(root, null);
    }

    /**
     * Indexes the tree rooted at {@code root} using {@code resolver} for {@link #resolvedName(Node)}.
     *
     * @param root     tree root node (typically the {@link Descriptor.Kind#RUN} node)
     * @param resolver optional run-scoped resolver
     * @return immutable index
     */
    public static RunIndex of(Node root, @Nullable Resolver resolver) {
        Objects.requireNonNull(root, "root");
        IdentityHashMap<Node, Node> parents = new IdentityHashMap<>();
        indexChildren(root, parents);
        return new RunIndex(parents, resolver);
    }

    /**
     * Returns the parent of {@code node}, or empty for the root node or unknown nodes.
     *
     * @param node tree node
     * @return parent node if present
     */
    public Optional<Node> parentOf(Node node) {
        Objects.requireNonNull(node, "node");
        return Optional.ofNullable(parents.get(node));
    }

    /**
     * Returns {@code node} if it is a {@link Descriptor.Kind#FEATURE}, or its nearest {@code FEATURE} ancestor.
     *
     * @param node tree node
     * @return owning feature node if present
     */
    public Optional<Node> featureOf(Node node) {
        Objects.requireNonNull(node, "node");
        for (Node current = node; current != null; current = parents.get(current)) {
            if (current.descriptor().kind() == Descriptor.Kind.FEATURE) {
                return Optional.of(current);
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the path from the root down to {@code node}, ending with {@code node}.
     *
     * @param node tree node
     * @return path from root to {@code node}
     */
    public List<Node> pathOf(Node node) {
        Objects.requireNonNull(node, "node");
        List<Node> path = new ArrayList<>();
        for (Node current = node; current != null; current = parents.get(current)) {
            path.add(current);
        }
        Collections.reverse(path);
        return List.copyOf(path);
    }

    /**
     * Returns the resolved display name of {@code node}, falling back to its raw name or id when blank or unresolved.
     *
     * @param node tree node
     * @return display name
     */
    public String resolvedName(Node node) {
        Objects.requireNonNull(node, "node");
        Descriptor descriptor = node.descriptor();
        String raw = descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
        if (resolver == null || descriptor.name().isBlank()) {
            return raw;
        }
        try {
            String resolved = resolver.text(descriptor.name());
            return resolved.isBlank() ? raw : resolved;
        } catch (RuntimeException ignored) {
            return raw;
        }
    }

    private static void indexChildren(Node parent, IdentityHashMap<Node, Node> parents) {
        if (parent instanceof Container container) {
            for (Node child : container.children()) {
                parents.put(child, parent);
                indexChildren(child, parents);
            }
        }
    }
}
