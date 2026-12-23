package io.github.pickleflow.reporting.teamcity;

import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.reporting.teamcity.ServiceMessages.locationHint;
import static io.github.pickleflow.reporting.teamcity.ServiceMessages.messageOf;
import static io.github.pickleflow.reporting.teamcity.ServiceMessages.stackTraceOf;

/**
 * Emits TeamCity service messages for a single PickleFlow run mirroring the whole execution tree, steps and arounds
 * included, for an IDE's test tree: what {@link TeamCityReporter#STEPS_KEY} turns on.
 *
 * <p>Features, Rules, Outlines, Examples and Scenarios map to {@code testSuiteStarted}/{@code testSuiteFinished}, steps
 * (and broken Feature leaves) to {@code testStarted}/{@code testFinished}. Each around is a suite too, holding what it
 * wraps: a scenario's around its steps, a feature's its rules and scenarios. A scenario's attempts after the first are
 * suites named {@code Attempt n} under it; an attempt that failed and was retried shows its failure as ignored, so a
 * scenario that passed on retry is not red. Every node carries its kind as {@code metainfo}, such as
 * {@value #SCENARIO_METAINFO}.</p>
 */
final class TeamCityTreeSession implements ReportSession {

    /** The {@code metainfo} of a scenario's suite, by which an IDE finds the scenario a failed step belongs to. */
    static final String SCENARIO_METAINFO = "scenario";

    private static final String ROOT_NODE_ID = "0";
    private static final String AROUND_METAINFO = "around";
    private static final String ATTEMPT_METAINFO = "attempt";

    private final PrintStream out;
    /** The tree, by descriptor id. */
    private final Map<String, String> parentIds = new HashMap<>();
    private final Map<String, Node> nodesById = new HashMap<>();
    /** The attempt each container is in, by descriptor id, when past its first. */
    private final Map<String, Integer> attempts = new HashMap<>();
    /** What was started, by the ids written, which tell apart the same node in different attempts. */
    private final Map<String, String> startedParents = new HashMap<>();
    /** The arounds open in a node, innermost first, and the suite of its current attempt, by the node's written id. */
    private final Map<String, Deque<String>> openArounds = new HashMap<>();
    private final Map<String, AttemptSuite> attemptSuites = new HashMap<>();
    /** The written ids of the scenarios a policy wraps, which may run them again. */
    private final Set<String> retriable = new HashSet<>();
    /**
     * What a retriable scenario wrote since a failure in its attempt, by its written id, until it is known whether the
     * attempt is retried.
     */
    private final Map<String, List<Deferred>> held = new HashMap<>();
    private final Set<Throwable> reportedFailures = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean anyTestFailed;

    TeamCityTreeSession(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(Event event) {
        Node node = event.node();
        switch (event) {
            case Started started -> started(node, started.attempt());
            case AroundStarted started -> aroundStarted(node, started.around().name());
            case AroundFinished finished -> aroundFinished(node, finished.around().name(), finished.result());
            case Completed completed -> completed(node, completed.result());
            case Finished ignored -> {
                // an attempt's outcome is known from its steps, and the node's from Completed
            }
        }
    }

    private void started(Node node, int attempt) {
        Descriptor descriptor = node.descriptor();
        if (descriptor.kind() == Descriptor.Kind.RUN) {
            if (attempt == 1) {
                indexTree(node, ROOT_NODE_ID);
            }
            return;
        }
        String descriptorId = descriptor.id();
        if (attempt == 1 || node instanceof Leaf) {
            ensureStarted(descriptorId, node);
            return;
        }
        String id = ensureStarted(descriptorId, node);
        resolve(id, true);
        closeAttemptSuite(id);
        attempts.put(descriptorId, attempt);
        AttemptSuite suite = new AttemptSuite(id + "#attempt" + attempt, "Attempt " + attempt);
        startedParents.put(suite.id(), id);
        attemptSuites.put(id, suite);
        emit("testSuiteStarted", "nodeId", suite.id(), "parentNodeId", id, "name", suite.name(),
                "metainfo", ATTEMPT_METAINFO);
    }

    private void aroundStarted(Node node, String name) {
        String owner = ownerOf(node);
        String key = ROOT_NODE_ID.equals(owner) ? ROOT_NODE_ID : ensureStarted(owner, node);
        String parent = container(owner);
        String id = unique(parent + "/" + name);
        startedParents.put(id, parent);
        emitIn(scenarioOf(owner), retried -> emit("testSuiteStarted", "nodeId", id, "parentNodeId", parent,
                "name", name, "metainfo", AROUND_METAINFO));
        openArounds.computeIfAbsent(key, ignored -> new ArrayDeque<>()).push(id);
    }

    private void aroundFinished(Node node, String name, Result result) {
        String owner = ownerOf(node);
        Deque<String> open = openArounds.get(display(owner));
        if (open == null || open.isEmpty()) {
            return;
        }
        String id = open.pop();
        String parent = startedParents.getOrDefault(id, ROOT_NODE_ID);
        String scenario = scenarioOf(owner);
        String duration = Long.toString(result.duration().toMillis());
        Throwable failure = result.failure();
        if (result.status() == Status.FAILED && failure != null && reportedFailures.add(failure)) {
            fail(scenario, id, parent, name, failure, duration, true);
        }
        emitIn(scenario, retried -> emit("testSuiteFinished", "nodeId", id, "parentNodeId", parent, "name", name,
                "duration", duration));
    }

    private void completed(Node node, Result result) {
        Descriptor descriptor = node.descriptor();
        if (descriptor.kind() == Descriptor.Kind.RUN) {
            if (result.status() == Status.FAILED) {
                emitUnreportedFailure(ROOT_NODE_ID, "", result.failure(), "PickleFlow run failed");
            }
            return;
        }
        String id = ensureStarted(descriptor.id(), node);
        String parent = startedParents.getOrDefault(id, ROOT_NODE_ID);
        String name = nameOf(descriptor);
        String duration = Long.toString(result.duration().toMillis());
        if (node instanceof Leaf) {
            completeTest(scenarioOf(descriptor.id()), id, parent, name, result, duration);
            return;
        }
        resolve(id, false);
        closeAttemptSuite(id);
        openArounds.remove(id);
        if (result.status() == Status.FAILED) {
            emitUnreportedFailure(id, name, result.failure(), name + " failed");
        }
        emit("testSuiteFinished", "nodeId", id, "parentNodeId", parent, "name", name, "duration", duration);
    }

    private void completeTest(@Nullable String scenario, String id, String parent, String name, Result result,
                              String duration) {
        Throwable failure = result.failure();
        switch (result.status()) {
            case FAILED -> {
                if (failure != null) {
                    reportedFailures.add(failure);
                }
                fail(scenario, id, parent, name, failure, duration, false);
            }
            case PENDING -> emitIn(scenario, retried -> emit("testIgnored", "nodeId", id, "parentNodeId", parent,
                    "name", name, "message", messageOf(failure, "Pending")));
            case SKIPPED -> emitIn(scenario, retried -> emit("testIgnored", "nodeId", id, "parentNodeId", parent,
                    "name", name, "message", "Skipped"));
            case PASSED -> { }
        }
        emitIn(scenario, retried -> emit("testFinished", "nodeId", id, "parentNodeId", parent, "name", name,
                "duration", duration));
    }

    /**
     * Fails node {@code id}, at once unless a policy may run its scenario again: then what the scenario writes is held
     * until it is known whether the attempt is retried, a retried failure shown as ignored on a test, and left to its
     * children on a suite.
     */
    private void fail(@Nullable String scenario, String id, String parent, String name, @Nullable Throwable failure,
                      String duration, boolean suite) {
        if (scenario != null && retriable.contains(scenario)) {
            held.putIfAbsent(scenario, new ArrayList<>());
        }
        emitIn(scenario, retried -> {
            if (!retried) {
                anyTestFailed = true;
                // a suite's duration is its children's: IntelliJ refuses one given
                emit("testFailed", "nodeId", id, "parentNodeId", parent, "name", name,
                        "message", messageOf(failure), "details", stackTraceOf(failure),
                        "duration", suite ? "" : duration);
            } else if (!suite) {
                emit("testIgnored", "nodeId", id, "parentNodeId", parent, "name", name,
                        "message", "Retried after: " + messageOf(failure));
            }
        });
    }

    /** Writes {@code message} now, or holds it when {@code scenario} holds what it writes. */
    private void emitIn(@Nullable String scenario, Deferred message) {
        List<Deferred> holding = scenario == null ? null : held.get(scenario);
        if (holding != null) {
            holding.add(message);
        } else {
            message.write(false);
        }
    }

    /** Writes what {@code scenario} held, knowing now whether its attempt is {@code retried}. */
    private void resolve(String scenario, boolean retried) {
        List<Deferred> holding = held.remove(scenario);
        if (holding != null) {
            holding.forEach(message -> message.write(retried));
        }
    }

    private void closeAttemptSuite(String id) {
        AttemptSuite suite = attemptSuites.remove(id);
        if (suite != null) {
            emit("testSuiteFinished", "nodeId", suite.id(), "parentNodeId", id, "name", suite.name());
        }
    }

    /**
     * Starts the node {@code descriptorId} unless it is, after the nodes holding it, and returns the id it is written
     * with: IntelliJ drops events of a node it was not told of, such as a scenario skipped before it started.
     */
    private String ensureStarted(String descriptorId, @Nullable Node fallback) {
        if (ROOT_NODE_ID.equals(descriptorId)) {
            return ROOT_NODE_ID;
        }
        String id = display(descriptorId);
        Node node = nodesById.get(descriptorId);
        if (node == null) {
            node = fallback;
        }
        if (startedParents.containsKey(id) || node == null) {
            return id;
        }
        String parentDescriptorId = parentIds.getOrDefault(descriptorId, ROOT_NODE_ID);
        ensureStarted(parentDescriptorId, null);
        String parent = container(parentDescriptorId);
        startedParents.put(id, parent);
        Descriptor descriptor = node.descriptor();
        String name = nameOf(descriptor);
        String location = locationHint(descriptor);
        String metainfo = descriptor.kind().name().toLowerCase(Locale.ROOT);
        if (node instanceof Leaf) {
            emitIn(scenarioOf(descriptorId), retried -> emit("testStarted", "nodeId", id, "parentNodeId", parent,
                    "name", name, "captureStandardOutput", "false", "locationHint", location, "metainfo", metainfo));
        } else {
            if (descriptor.kind() == Descriptor.Kind.SCENARIO && !node.policies().isEmpty()) {
                retriable.add(id);
            }
            emit("testSuiteStarted", "nodeId", id, "parentNodeId", parent, "name", name, "locationHint", location,
                    "metainfo", metainfo);
        }
        return id;
    }

    /** The node whose arounds an around of {@code node} is among: the root for the run's. */
    private static String ownerOf(Node node) {
        return node.descriptor().kind() == Descriptor.Kind.RUN ? ROOT_NODE_ID : node.descriptor().id();
    }

    /** The id node {@code descriptorId} is written with: its own, plus the attempts of the nodes holding it. */
    private String display(String descriptorId) {
        return ROOT_NODE_ID.equals(descriptorId) ? ROOT_NODE_ID
                : descriptorId + attemptSuffix(parentIds.get(descriptorId));
    }

    private String attemptSuffix(@Nullable String descriptorId) {
        if (descriptorId == null || ROOT_NODE_ID.equals(descriptorId)) {
            return "";
        }
        int attempt = attempts.getOrDefault(descriptorId, 1);
        return (attempt > 1 ? "#" + attempt : "") + attemptSuffix(parentIds.get(descriptorId));
    }

    /** Where the children of {@code descriptorId} go: its innermost open around, its attempt, or itself. */
    private String container(String descriptorId) {
        String id = display(descriptorId);
        Deque<String> open = openArounds.get(id);
        if (open != null && !open.isEmpty()) {
            return open.peek();
        }
        AttemptSuite attempt = attemptSuites.get(id);
        return attempt != null ? attempt.id() : id;
    }

    /** The written id of the scenario {@code descriptorId} is, or is in, or {@code null}. */
    private @Nullable String scenarioOf(String descriptorId) {
        String current = descriptorId;
        while (current != null && !ROOT_NODE_ID.equals(current)) {
            Node node = nodesById.get(current);
            if (node != null && node.descriptor().kind() == Descriptor.Kind.SCENARIO) {
                return display(current);
            }
            current = parentIds.get(current);
        }
        return null;
    }

    private String unique(String id) {
        String candidate = id;
        for (int n = 2; startedParents.containsKey(candidate); n++) {
            candidate = id + "~" + n;
        }
        return candidate;
    }

    private static String nameOf(Descriptor descriptor) {
        return descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
    }

    /**
     * Reports what failed in a container that none of its nodes did: its own failure, unless it is or wraps one already
     * reported, and what failed closing it, which the engine adds to that failure as suppressed. On a node as one
     * failure of the node, the first's message, all their stack traces as details; on the root, which is no node of
     * the tree, as messages.
     */
    private void emitUnreportedFailure(String nodeId, String name, @Nullable Throwable failure,
                                       String fallbackMessage) {
        boolean root = ROOT_NODE_ID.equals(nodeId);
        if (failure == null) {
            if (!root) {
                failSuite(nodeId, name, fallbackMessage, "");
            } else if (!anyTestFailed) {
                emit("message", "nodeId", nodeId, "text", fallbackMessage, "status", "ERROR");
            }
            return;
        }
        List<Throwable> unreported = new ArrayList<>();
        Throwable cause = failure.getCause();
        boolean causedByReportedTest = reportedFailures.contains(failure)
                || (cause != null && reportedFailures.contains(cause));
        if (!causedByReportedTest && reportedFailures.add(failure)) {
            unreported.add(failure);
        }
        for (Throwable suppressed : failure.getSuppressed()) {
            if (reportedFailures.add(suppressed)) {
                unreported.add(suppressed);
            }
        }
        if (unreported.isEmpty()) {
            return;
        }
        if (!root) {
            String details;
            if (unreported.contains(failure)) {
                details = stackTraceOf(failure); // which lists what it suppressed
            } else {
                StringBuilder suppressed = new StringBuilder();
                unreported.forEach(throwable -> suppressed.append(stackTraceOf(throwable)));
                details = suppressed.toString();
            }
            failSuite(nodeId, name, messageOf(unreported.get(0), fallbackMessage), details);
            return;
        }
        for (Throwable throwable : unreported) {
            emit("message",
                    "nodeId", nodeId,
                    "text", messageOf(throwable, fallbackMessage),
                    "errorDetails", stackTraceOf(throwable),
                    "status", "ERROR");
        }
    }

    private void failSuite(String id, String name, String message, String details) {
        anyTestFailed = true;
        emit("testFailed", "nodeId", id, "parentNodeId", startedParents.getOrDefault(id, ROOT_NODE_ID),
                "name", name, "message", message, "details", details);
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

    /** A message written once it is known whether the attempt it belongs to is retried. */
    @FunctionalInterface
    private interface Deferred {

        /**
         * @param retried whether another attempt of its scenario followed
         */
        void write(boolean retried);
    }

    /** The suite of a scenario's attempt after its first. */
    private record AttemptSuite(String id, String name) { }
}
