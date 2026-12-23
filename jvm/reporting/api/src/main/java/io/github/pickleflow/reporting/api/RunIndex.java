package io.github.pickleflow.reporting.api;

import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Lightweight, immutable parent and name index of an execution tree for streaming reporters.
 *
 * <p>Safe for concurrent reads once constructed via {@link #of(Node)}.</p>
 */
public final class RunIndex {

    private final IdentityHashMap<Node, Node> parents;

    private RunIndex(IdentityHashMap<Node, Node> parents) {
        this.parents = parents;
    }

    /**
     * Indexes the tree rooted at {@code root}.
     *
     * @param root tree root node (typically the {@link Descriptor.Kind#RUN} node)
     * @return immutable index
     */
    public static RunIndex of(Node root) {
        Objects.requireNonNull(root, "root");
        IdentityHashMap<Node, Node> parents = new IdentityHashMap<>();
        indexChildren(root, parents);
        return new RunIndex(parents);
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
     * Returns the display name of {@code node}: its name, or its id when the name is blank. Names are as the feature
     * writes them, so it needs no index: every reporter names a node the same way, before the run starts too.
     *
     * @param node tree node
     * @return display name
     */
    public static String displayName(Node node) {
        Objects.requireNonNull(node, "node");
        Descriptor descriptor = node.descriptor();
        return descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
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
