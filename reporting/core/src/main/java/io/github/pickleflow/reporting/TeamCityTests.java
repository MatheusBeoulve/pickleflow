package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.reporting.ServiceMessages.locationHint;
import static io.github.pickleflow.reporting.ServiceMessages.messageOf;
import static io.github.pickleflow.reporting.ServiceMessages.stackTraceOf;

/**
 * Writes TeamCity service messages for one run, its scenarios the tests, as TeamCity counts and tracks them.
 *
 * <p>Features, Rules, Outlines, and Examples map to {@code testSuiteStarted}/{@code testSuiteFinished}, while
 * Scenarios (and broken Feature leaves) map to {@code testStarted}/{@code testFinished} so retries inside a scenario
 * report a single clean lifecycle. Steps and arounds are not reported: a scenario is one test, as TeamCity counts and
 * tracks it; {@link TeamCityTree} shows them, for IDEs.</p>
 */
final class TeamCityTests implements RunListener {

    private static final String ROOT_NODE_ID = "0";

    private final Appendable out;
    /** The flow of what is written now: the feature of the node the event is of, none for the run's. */
    private @Nullable String flow;
    private final Map<String, String> parentIds = new HashMap<>();
    private final Map<String, PlanNode> nodesById = new HashMap<>();
    private final Set<String> startedIds = new HashSet<>();
    private final Set<String> reportedFailures = new HashSet<>();
    private @Nullable String runId;
    private boolean anyTestFailed;

    TeamCityTests(Appendable out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(RunEvent event) {
        String nodeId;
        flow = null;
        switch (event) {
            case Plan plan -> {
                indexTree(plan.root(), ROOT_NODE_ID);
                runId = plan.root().id();
                return;
            }
            case NodeStarted started -> nodeId = started.node();
            case NodeCompleted completed -> nodeId = completed.node();
            case Published published -> {
                flow = flowOf(published.node());
                emitPublished(published);
                return;
            }
            default -> {
                return;
            }
        }
        flow = flowOf(nodeId);
        if (nodeId.equals(runId)) {
            if (event instanceof NodeCompleted completed && completed.outcome().status() == Status.FAILED) {
                emitUnreportedFailure(ROOT_NODE_ID, completed.outcome().failure(), "PickleFlow run failed");
            }
            return;
        }
        PlanNode node = nodesById.get(nodeId);
        if (node == null || node.kind() == Kind.STEP) {
            return;
        }

        String parentId = parentIds.getOrDefault(nodeId, ROOT_NODE_ID);
        String name = node.displayName();
        boolean isTest = node.kind() == Kind.SCENARIO || node.leaf();
        String locationHint = locationHint(node);

        if (event instanceof NodeStarted) {
            if (startedIds.add(nodeId)) {
                emitStart(isTest, nodeId, parentId, name, locationHint);
            }
        } else {
            Outcome result = ((NodeCompleted) event).outcome();
            if (isTest) {
                completeTest(nodeId, parentId, name, locationHint, result);
            } else {
                completeSuite(nodeId, parentId, name, locationHint, result);
            }
        }
    }

    private void completeTest(String nodeId, String parentId, String name, String locationHint, Outcome result) {
        Status status = result.status();
        long durationMs = result.duration().toMillis();
        // IntelliJ's GeneralIdBasedToSMTRunnerEventsConvertor.onTestIgnored requires the node to already exist
        // (registered by testStarted) or it silently drops the test from the results tree.
        if (startedIds.add(nodeId)) {
            ensureSuiteStarted(parentId);
            emitStart(true, nodeId, parentId, name, locationHint);
        }
        if (status == Status.FAILED) {
            Failure failure = result.failure();
            anyTestFailed = true;
            if (failure != null) {
                reportedFailures.add(failure.id());
            }
            emit("testFailed",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "message", messageOf(failure),
                    "details", stackTraceOf(failure));
        } else if (status == Status.PENDING || status == Status.SKIPPED) {
            emit("testIgnored",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "message", status == Status.PENDING ? messageOf(result.failure(), "Pending") : "Skipped");
        }
        emit("testFinished",
                "nodeId", nodeId,
                "parentNodeId", parentId,
                "name", name,
                "duration", Long.toString(durationMs));
    }

    private void completeSuite(String nodeId, String parentId, String name, String locationHint, Outcome result) {
        if (startedIds.add(nodeId)) {
            ensureSuiteStarted(parentId);
            emitStart(false, nodeId, parentId, name, locationHint);
        }
        if (result.status() == Status.FAILED) {
            emitUnreportedFailure(nodeId, result.failure(), name + " failed");
        }
        emit("testSuiteFinished",
                "nodeId", nodeId,
                "parentNodeId", parentId,
                "name", name,
                "duration", Long.toString(result.duration().toMillis()));
    }

    private void emitUnreportedFailure(String nodeId, @Nullable Failure failure, String fallbackMessage) {
        if (failure == null) {
            if (!anyTestFailed || !ROOT_NODE_ID.equals(nodeId)) {
                emit("message", "nodeId", nodeId, "text", fallbackMessage, "status", "ERROR");
            }
            return;
        }
        String cause = failure.causeId();
        boolean causedByReportedTest = reportedFailures.contains(failure.id())
                || (cause != null && reportedFailures.contains(cause));
        if (!causedByReportedTest) {
            reportedFailures.add(failure.id());
            emit("message",
                    "nodeId", nodeId,
                    "text", messageOf(failure, fallbackMessage),
                    "errorDetails", stackTraceOf(failure),
                    "status", "ERROR");
        }
        for (Failure suppressed : failure.suppressed()) {
            if (reportedFailures.add(suppressed.id())) {
                emit("message",
                        "nodeId", nodeId,
                        "text", messageOf(suppressed, fallbackMessage),
                        "errorDetails", stackTraceOf(suppressed),
                        "status", "ERROR");
            }
        }
    }

    private void emitPublished(Published published) {
        PublishedLines.line(published).ifPresent(line -> {
            String owner = ownerOf(published.node());
            if (!ROOT_NODE_ID.equals(owner) && startedIds.add(owner)) {
                PlanNode node = nodesById.get(owner);
                if (node != null) {
                    String parentId = parentIds.getOrDefault(owner, ROOT_NODE_ID);
                    ensureSuiteStarted(parentId);
                    emitStart(node.kind() == Kind.SCENARIO || node.leaf(), owner, parentId,
                            node.displayName(), locationHint(node));
                }
            }
            emit("testStdOut", "nodeId", owner, "out", line + "\n");
        });
    }

    /** The scenario, broken feature leaf, or container owning {@code nodeId}; {@link #ROOT_NODE_ID} for the run. */
    private String ownerOf(String nodeId) {
        if (nodeId.equals(runId)) {
            return ROOT_NODE_ID;
        }
        String current = nodeId;
        while (current != null && !ROOT_NODE_ID.equals(current)) {
            PlanNode node = nodesById.get(current);
            if (node != null && (node.kind() == Kind.SCENARIO || node.leaf())) {
                return node.id();
            }
            current = parentIds.get(current);
        }
        return nodesById.containsKey(nodeId) ? nodeId : ROOT_NODE_ID;
    }

    private void emitStart(boolean isTest, String nodeId, String parentId, String name, String locationHint) {
        if (isTest) {
            emit("testStarted",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "captureStandardOutput", "false",
                    "locationHint", locationHint);
        } else {
            emit("testSuiteStarted",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "locationHint", locationHint);
        }
    }

    private void ensureSuiteStarted(String suiteId) {
        if (ROOT_NODE_ID.equals(suiteId) || startedIds.contains(suiteId)) {
            return;
        }
        PlanNode suite = nodesById.get(suiteId);
        if (suite == null) {
            return;
        }
        String grandParentId = parentIds.getOrDefault(suiteId, ROOT_NODE_ID);
        ensureSuiteStarted(grandParentId);
        if (startedIds.add(suiteId)) {
            emitStart(false, suiteId, grandParentId, suite.displayName(), locationHint(suite));
        }
    }

    /** The id of the feature node {@code id} is, or is in: features run in parallel, each in its own flow. */
    private @Nullable String flowOf(String id) {
        for (String current = id; current != null && !ROOT_NODE_ID.equals(current); current = parentIds.get(current)) {
            PlanNode node = nodesById.get(current);
            if (node != null && node.kind() == Kind.FEATURE) {
                return current;
            }
        }
        return null;
    }

    private void indexTree(PlanNode node, String parentId) {
        String id = node.id();
        String nextParent = node.kind() == Kind.RUN ? ROOT_NODE_ID : id;
        if (node.kind() != Kind.RUN) {
            parentIds.put(id, parentId);
            nodesById.put(id, node);
        }
        for (PlanNode child : node.children()) {
            indexTree(child, nextParent);
        }
    }

    @Override
    public void close() {
        // every message is written as it comes
    }

    private void emit(String messageName, String... kvPairs) {
        ServiceMessages.emit(out, flow, messageName, kvPairs);
    }
}
