package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A run as it was told so far: its plan, indexed by node id, and how each node completed. What a report builds on to
 * know where a node is, or to write from the whole run once it is closed.
 *
 * @since 0.1.0
 */
public final class RunRecord implements RunListener {

    private @Nullable PlanNode root;
    private final Map<String, PlanNode> nodes = new HashMap<>();
    private final Map<String, PlanNode> parents = new HashMap<>();
    private final Map<String, NodeCompleted> completed = new HashMap<>();
    private final List<Published> published = new ArrayList<>();

    /** Creates a record of nothing yet. */
    public RunRecord() {
        // told of the run through on
    }

    /**
     * @throws IllegalArgumentException if two nodes of the plan have the same id
     */
    @Override
    public void on(RunEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof Plan plan && root == null) {
            index(plan.root(), null);
            root = plan.root();
        } else if (event instanceof NodeCompleted done) {
            completed.put(done.node(), done);
        } else if (event instanceof Published told) {
            published.add(told);
        }
    }

    private void index(PlanNode node, @Nullable PlanNode parent) {
        if (nodes.putIfAbsent(node.id(), node) != null) {
            throw new IllegalArgumentException("two nodes of the run have the id '" + node.id() + "'");
        }
        if (parent != null) {
            parents.put(node.id(), parent);
        }
        for (PlanNode child : node.children()) {
            index(child, node);
        }
    }

    @Override
    public void close() {
        // it holds nothing to let go of
    }

    /**
     * @return the run's node, the root of its plan, once the plan was told of
     */
    public Optional<PlanNode> root() {
        return Optional.ofNullable(root);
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
        for (PlanNode node = nodes.get(Objects.requireNonNull(id, "id")); node != null; node = parents.get(node.id())) {
            if (node.kind() == kind) {
                return Optional.of(node);
            }
        }
        return Optional.empty();
    }

    /**
     * @param id a node's id
     * @return how it completed, all its attempts done, unless it did not
     */
    public Optional<NodeCompleted> completed(String id) {
        return Optional.ofNullable(completed.get(Objects.requireNonNull(id, "id")));
    }

    /**
     * @param node a node of the run
     * @return what was published of it and of the nodes it holds, in the order told of
     */
    public List<Published> published(PlanNode node) {
        Objects.requireNonNull(node, "node");
        return published.stream().filter(told -> within(told.node(), node.id())).toList();
    }

    private boolean within(String id, String ancestor) {
        for (PlanNode node = nodes.get(id); node != null; node = parents.get(node.id())) {
            if (node.id().equals(ancestor)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param node a node of the run
     * @return the scenarios it is or holds, those of its rules and outlines included, in the order of the plan
     */
    public List<PlanNode> scenarios(PlanNode node) {
        Objects.requireNonNull(node, "node");
        List<PlanNode> scenarios = new ArrayList<>();
        collect(node, scenarios);
        return List.copyOf(scenarios);
    }

    private static void collect(PlanNode node, List<PlanNode> scenarios) {
        if (node.kind() == Kind.SCENARIO) {
            scenarios.add(node);
            return;
        }
        for (PlanNode child : node.children()) {
            collect(child, scenarios);
        }
    }

    /**
     * How a node ended in effect: a scenario, or a node that runs as one piece, as it completed; any other node failed
     * when it or a node it holds failed, else pending when it or one it holds is, else as it completed. A node that did
     * not complete was skipped.
     *
     * @param node a node of the run
     * @return its status, in effect
     */
    public Status status(PlanNode node) {
        Objects.requireNonNull(node, "node");
        NodeCompleted done = completed.get(node.id());
        Status own = done == null ? Status.SKIPPED : done.outcome().status();
        if (node.kind() == Kind.SCENARIO || node.leaf() || own == Status.FAILED) {
            return own;
        }
        boolean pending = own == Status.PENDING;
        for (PlanNode child : node.children()) {
            Status status = status(child);
            if (status == Status.FAILED) {
                return Status.FAILED;
            }
            pending |= status == Status.PENDING;
        }
        return pending ? Status.PENDING : own;
    }
}
