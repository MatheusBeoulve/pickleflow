package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.PlanNode;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A run's planned tree, indexed by node id: each node's parent, and the feature and scenario it is in. Safe to read
 * from several threads once built.
 *
 * @since 0.1.0
 */
public final class RunTree {

    private final PlanNode root;
    private final Map<String, PlanNode> nodes;
    private final Map<String, PlanNode> parents;

    private RunTree(PlanNode root, Map<String, PlanNode> nodes, Map<String, PlanNode> parents) {
        this.root = root;
        this.nodes = nodes;
        this.parents = parents;
    }

    /**
     * @param root the run's tree
     * @return it, indexed
     * @throws IllegalArgumentException if two of its nodes have the same id
     */
    public static RunTree of(PlanNode root) {
        Objects.requireNonNull(root, "root");
        Map<String, PlanNode> nodes = new HashMap<>();
        Map<String, PlanNode> parents = new HashMap<>();
        index(root, null, nodes, parents);
        return new RunTree(root, Map.copyOf(nodes), Map.copyOf(parents));
    }

    private static void index(PlanNode node, @Nullable PlanNode parent, Map<String, PlanNode> nodes,
                              Map<String, PlanNode> parents) {
        if (nodes.putIfAbsent(node.id(), node) != null) {
            throw new IllegalArgumentException("two nodes of the run have the id '" + node.id() + "'");
        }
        if (parent != null) {
            parents.put(node.id(), parent);
        }
        for (PlanNode child : node.children()) {
            index(child, node, nodes, parents);
        }
    }

    /**
     * @return the run's node, the root of the tree
     */
    public PlanNode root() {
        return root;
    }

    /**
     * @param id a node's id
     * @return the node, if the run has it
     */
    public Optional<PlanNode> node(String id) {
        return Optional.ofNullable(nodes.get(Objects.requireNonNull(id, "id")));
    }

    /**
     * @param id a node's id
     * @return the node holding it, unless it is the root or not of the run
     */
    public Optional<PlanNode> parent(String id) {
        return Optional.ofNullable(parents.get(Objects.requireNonNull(id, "id")));
    }

    /**
     * @param id a node's id
     * @return the nodes from the root down to it, it last; empty when the run has no such node
     */
    public List<PlanNode> path(String id) {
        List<PlanNode> path = new ArrayList<>();
        for (PlanNode current = nodes.get(Objects.requireNonNull(id, "id")); current != null;
                current = parents.get(current.id())) {
            path.add(current);
        }
        Collections.reverse(path);
        return List.copyOf(path);
    }

    /**
     * @param id a node's id
     * @return the feature it is, or is in
     */
    public Optional<PlanNode> feature(String id) {
        return nearest(id, Kind.FEATURE);
    }

    /**
     * @param id a node's id
     * @return the scenario it is, or is in
     */
    public Optional<PlanNode> scenario(String id) {
        return nearest(id, Kind.SCENARIO);
    }

    private Optional<PlanNode> nearest(String id, Kind kind) {
        for (PlanNode current = nodes.get(Objects.requireNonNull(id, "id")); current != null;
                current = parents.get(current.id())) {
            if (current.kind() == kind) {
                return Optional.of(current);
            }
        }
        return Optional.empty();
    }
}
