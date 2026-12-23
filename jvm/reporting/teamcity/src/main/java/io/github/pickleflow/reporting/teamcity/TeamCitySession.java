package io.github.pickleflow.reporting.teamcity;

import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.reporting.teamcity.ServiceMessages.locationHint;
import static io.github.pickleflow.reporting.teamcity.ServiceMessages.messageOf;
import static io.github.pickleflow.reporting.teamcity.ServiceMessages.stackTraceOf;

/**
 * Emits hierarchical TeamCity service messages for a single PickleFlow run.
 *
 * <p>Features, Rules, Outlines, and Examples map to {@code testSuiteStarted}/{@code testSuiteFinished}, while
 * Scenarios (and broken Feature leaves) map to {@code testStarted}/{@code testFinished} so retries inside a scenario
 * report a single clean lifecycle. Steps and arounds are not reported: a scenario is one test, as TeamCity counts and
 * tracks it; {@link TeamCityTreeSession} shows them, for IDEs.</p>
 */
final class TeamCitySession implements ReportSession {

    private static final String ROOT_NODE_ID = "0";

    private final PrintStream out;
    private final Map<String, String> parentIds = new HashMap<>();
    private final Map<String, Node> nodesById = new HashMap<>();
    private final Set<String> startedIds = new HashSet<>();
    private final Set<Throwable> reportedFailures = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean anyTestFailed;

    TeamCitySession(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(Event event) {
        Node node = event.node();
        Descriptor descriptor = node.descriptor();
        Descriptor.Kind kind = descriptor.kind();

        if (kind == Descriptor.Kind.RUN) {
            if (event instanceof Started) {
                indexTree(node, ROOT_NODE_ID);
            } else if (event instanceof Completed completed && completed.result().status() == Status.FAILED) {
                emitUnreportedFailure(ROOT_NODE_ID, completed.result().failure(), "PickleFlow run failed");
            }
            return;
        }
        if (kind == Descriptor.Kind.STEP) {
            return;
        }

        String nodeId = descriptor.id();
        String parentId = parentIds.getOrDefault(nodeId, ROOT_NODE_ID);
        String name = descriptor.name().isBlank() ? nodeId : descriptor.name();
        boolean isTest = kind == Descriptor.Kind.SCENARIO || !(node instanceof Container);
        String locationHint = locationHint(descriptor);

        if (event instanceof Started) {
            if (startedIds.add(nodeId)) {
                emitStart(isTest, nodeId, parentId, name, locationHint);
            }
        } else if (event instanceof Completed completed) {
            Result result = completed.result();
            if (isTest) {
                completeTest(nodeId, parentId, name, locationHint, result);
            } else {
                completeSuite(nodeId, parentId, name, locationHint, result);
            }
        }
    }

    private void completeTest(String nodeId, String parentId, String name, String locationHint, Result result) {
        Status status = result.status();
        long durationMs = result.duration().toMillis();
        // IntelliJ's GeneralIdBasedToSMTRunnerEventsConvertor.onTestIgnored requires the node to already exist
        // (registered by testStarted) or it silently drops the test from the results tree.
        if (startedIds.add(nodeId)) {
            ensureSuiteStarted(parentId);
            emitStart(true, nodeId, parentId, name, locationHint);
        }
        if (status == Status.FAILED) {
            Throwable failure = result.failure();
            anyTestFailed = true;
            if (failure != null) {
                reportedFailures.add(failure);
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

    private void completeSuite(String nodeId, String parentId, String name, String locationHint, Result result) {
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

    private void emitUnreportedFailure(String nodeId, @Nullable Throwable failure, String fallbackMessage) {
        if (failure == null) {
            if (!anyTestFailed || !ROOT_NODE_ID.equals(nodeId)) {
                emit("message", "nodeId", nodeId, "text", fallbackMessage, "status", "ERROR");
            }
            return;
        }
        Throwable cause = failure.getCause();
        boolean causedByReportedTest = reportedFailures.contains(failure)
                || (cause != null && reportedFailures.contains(cause));
        if (!causedByReportedTest) {
            reportedFailures.add(failure);
            emit("message",
                    "nodeId", nodeId,
                    "text", messageOf(failure, fallbackMessage),
                    "errorDetails", stackTraceOf(failure),
                    "status", "ERROR");
        }
        for (Throwable suppressed : failure.getSuppressed()) {
            if (reportedFailures.add(suppressed)) {
                emit("message",
                        "nodeId", nodeId,
                        "text", messageOf(suppressed, fallbackMessage),
                        "errorDetails", stackTraceOf(suppressed),
                        "status", "ERROR");
            }
        }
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
        Node suite = nodesById.get(suiteId);
        if (suite == null) {
            return;
        }
        String grandParentId = parentIds.getOrDefault(suiteId, ROOT_NODE_ID);
        ensureSuiteStarted(grandParentId);
        if (startedIds.add(suiteId)) {
            Descriptor descriptor = suite.descriptor();
            String suiteName = descriptor.name().isBlank() ? suiteId : descriptor.name();
            emitStart(false, suiteId, grandParentId, suiteName, locationHint(descriptor));
        }
    }

    private void indexTree(Node node, String parentId) {
        String id = node.descriptor().id();
        String nextParent = node.descriptor().kind() == Descriptor.Kind.RUN ? ROOT_NODE_ID : id;
        if (node.descriptor().kind() != Descriptor.Kind.RUN) {
            parentIds.put(id, parentId);
            nodesById.put(id, node);
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                indexTree(child, nextParent);
            }
        }
    }

    private void emit(String messageName, String... kvPairs) {
        ServiceMessages.emit(out, messageName, kvPairs);
    }
}
