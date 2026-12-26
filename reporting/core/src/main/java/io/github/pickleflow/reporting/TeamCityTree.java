package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.AroundFinished;
import io.github.pickleflow.interchange.events.AroundKind;
import io.github.pickleflow.interchange.events.AroundStarted;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanPolicy;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.reporting.ServiceMessages.locationHint;
import static io.github.pickleflow.reporting.ServiceMessages.messageOf;
import static io.github.pickleflow.reporting.ServiceMessages.stackTraceOf;

/**
 * Writes TeamCity service messages for one run mirroring the execution tree, steps included and arounds when shown, for
 * an IDE's test tree.
 *
 * <p>Features, Rules, Outlines, Examples and Scenarios map to {@code testSuiteStarted}/{@code testSuiteFinished}, steps
 * (and broken Feature leaves) to {@code testStarted}/{@code testFinished}. Each around shown is a suite too, holding
 * what it wraps: a scenario's around its steps, a feature's its rules and scenarios. It is named with its kind, such as
 * {@code @fraud-check (around)} or {@code @Mock (configurer)}, which is its {@code metainfo} too; with arounds hidden,
 * what they wrap sits in the node they wrap, and what fails in one fails that node. A scenario's attempts after the
 * first are suites named {@code Attempt n} under it; an attempt that failed and was retried shows its failure as the
 * failed node's {@code testStdErr}, not as its state, so a scenario that passed on retry passes, as its last attempt
 * did, and one whose retries ran out fails through its last attempt only: a scenario a policy declares it may run again
 * ({@link PlanPolicy#RERUNS}) holds what fails in it until it is known whether it does. What was logged or attached in a
 * node is its {@code testStdOut}. Every node carries its kind as {@code metainfo}, such as
 * {@value #SCENARIO_METAINFO}.</p>
 */
final class TeamCityTree implements RunListener {

    /** The {@code metainfo} of a scenario's suite, by which an IDE finds the scenario a failed step belongs to. */
    static final String SCENARIO_METAINFO = "scenario";

    private static final String ROOT_NODE_ID = "0";
    private static final String ATTEMPT_METAINFO = "attempt";

    private final Appendable out;
    private final boolean arounds;
    /** The flow of what is written now: the feature of the node the event is of, none for the run's. */
    private @Nullable String flow;
    /** The tree, by descriptor id. */
    private final Map<String, String> parentIds = new HashMap<>();
    private final Map<String, PlanNode> nodesById = new HashMap<>();
    /** The attempt each container is in, by descriptor id, when past its first. */
    private final Map<String, Integer> attempts = new HashMap<>();
    /**
     * How many attempts of each container started, by the id it is written with: events carry no attempt number, a
     * node's attempts running one after another, and an attempt of the node holding it writes it under a new id.
     */
    private final Map<String, Integer> startedAttempts = new HashMap<>();
    /** What was started, by the ids written, which tell apart the same node in different attempts. */
    private final Map<String, String> startedParents = new HashMap<>();
    /** The arounds open in a node, innermost first, and the suite of its current attempt, by the node's written id. */
    private final Map<String, Deque<String>> openArounds = new HashMap<>();
    private final Map<String, AttemptSuite> attemptSuites = new HashMap<>();
    /** The written ids of the scenarios a policy declares it may run again ({@link PlanPolicy#RERUNS}). */
    private final Set<String> rerun = new HashSet<>();
    /**
     * What a scenario that may run again wrote since a failure in its attempt, by its written id, until it is known
     * whether the attempt is retried: the scenario's next event says, starting again or completing.
     */
    private final Map<String, List<Deferred>> held = new HashMap<>();
    private final Set<String> reportedFailures = new HashSet<>();
    private @Nullable PlanNode runRoot;
    private boolean anyTestFailed;

    /**
     * @param out     where to write the messages
     * @param arounds whether to show the arounds and configurers wrapping the nodes
     */
    TeamCityTree(Appendable out, boolean arounds) {
        this.out = Objects.requireNonNull(out, "out");
        this.arounds = arounds;
    }

    @Override
    public void on(RunEvent event) {
        flow = switch (event) {
            case Plan ignored -> null;
            case NodeStarted started -> flowOf(started.node());
            case NodeFinished finished -> flowOf(finished.node());
            case NodeCompleted completed -> flowOf(completed.node());
            case AroundStarted started -> flowOf(started.node());
            case AroundFinished finished -> flowOf(finished.node());
            case Published published -> flowOf(published.node());
        };
        switch (event) {
            case Plan plan -> {
                indexTree(plan.root(), ROOT_NODE_ID);
                runRoot = plan.root();
            }
            case NodeStarted started -> node(started.node()).ifPresent(this::started);
            case AroundStarted started -> {
                if (arounds) {
                    node(started.node()).ifPresent(node -> aroundStarted(node, started.around(), started.kind()));
                }
            }
            case AroundFinished finished -> {
                if (arounds) {
                    node(finished.node()).ifPresent(node -> aroundFinished(node, finished.around(), finished.kind(),
                            finished.outcome()));
                }
            }
            case NodeCompleted completed -> node(completed.node())
                    .ifPresent(node -> completed(node, completed.outcome()));
            case Published published -> node(published.node()).ifPresent(node -> published(node, published));
            case NodeFinished ignored -> {
                // an attempt's outcome is known from its steps, and the node's from NodeCompleted
            }
        }
    }

    private Optional<PlanNode> node(String id) {
        PlanNode run = runRoot;
        if (run != null && run.id().equals(id)) {
            return Optional.of(run);
        }
        return Optional.ofNullable(nodesById.get(id));
    }

    private void started(PlanNode node) {
        if (node.kind() == Kind.RUN) {
            return;
        }
        String descriptorId = node.id();
        String id = ensureStarted(descriptorId, node);
        if (node.leaf()) {
            return;
        }
        int attempt = startedAttempts.merge(id, 1, Integer::sum);
        if (attempt == 1) {
            return;
        }
        resolve(id, true);
        closeAttemptSuite(id);
        attempts.put(descriptorId, attempt);
        AttemptSuite suite = new AttemptSuite(id + "#attempt" + attempt, "Attempt " + attempt);
        startedParents.put(suite.id(), id);
        attemptSuites.put(id, suite);
        emit("testSuiteStarted", "nodeId", suite.id(), "parentNodeId", id, "name", suite.name(),
                "metainfo", ATTEMPT_METAINFO);
    }

    /** Writes what was logged or attached in {@code node} as its output, when reports know the type. */
    private void published(PlanNode node, Published published) {
        PublishedLines.line(published).ifPresent(line -> {
            String owner = ownerOf(node);
            String id = ROOT_NODE_ID.equals(owner) ? ROOT_NODE_ID : ensureStarted(owner, node);
            emitIn(scenarioOf(owner), retried -> emit("testStdOut", "nodeId", id, "out", line + "\n"));
        });
    }

    private void aroundStarted(PlanNode node, String around, AroundKind kind) {
        String name = shownName(around, kind);
        String owner = ownerOf(node);
        String key = ROOT_NODE_ID.equals(owner) ? ROOT_NODE_ID : ensureStarted(owner, node);
        String parent = container(owner);
        String id = unique(parent + "/" + name);
        startedParents.put(id, parent);
        emitIn(scenarioOf(owner), retried -> emit("testSuiteStarted", "nodeId", id, "parentNodeId", parent,
                "name", name, "metainfo", metainfo(kind)));
        openArounds.computeIfAbsent(key, ignored -> new ArrayDeque<>()).push(id);
    }

    private void aroundFinished(PlanNode node, String around, AroundKind kind, Outcome result) {
        String name = shownName(around, kind);
        String owner = ownerOf(node);
        Deque<String> open = openArounds.get(display(owner));
        if (open == null || open.isEmpty()) {
            return;
        }
        String id = open.pop();
        String parent = startedParents.getOrDefault(id, ROOT_NODE_ID);
        String scenario = scenarioOf(owner);
        String duration = Long.toString(result.duration().toMillis());
        Failure failure = result.failure();
        if (result.status() == Status.FAILED && failure != null && reportedFailures.add(failure.id())) {
            fail(scenario, id, parent, name, failure, duration, true);
        }
        emitIn(scenario, retried -> emit("testSuiteFinished", "nodeId", id, "parentNodeId", parent, "name", name,
                "duration", duration));
    }

    /** An around's name as the tree shows it, with its kind, such as {@code @fraud-check (around)}. */
    private static String shownName(String around, AroundKind kind) {
        return around + " (" + metainfo(kind) + ")";
    }

    /** An around's {@code metainfo}: its kind, {@code around} or {@code configurer}. */
    private static String metainfo(AroundKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    private void completed(PlanNode node, Outcome result) {
        if (node.kind() == Kind.RUN) {
            if (result.status() == Status.FAILED) {
                emitUnreportedFailure(ROOT_NODE_ID, "", result.failure(), "PickleFlow run failed");
            }
            return;
        }
        String id = ensureStarted(node.id(), node);
        String parent = startedParents.getOrDefault(id, ROOT_NODE_ID);
        String name = node.displayName();
        String duration = Long.toString(result.duration().toMillis());
        if (node.leaf()) {
            completeTest(scenarioOf(node.id()), id, parent, name, result, duration);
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

    private void completeTest(@Nullable String scenario, String id, String parent, String name, Outcome result,
                              String duration) {
        Failure failure = result.failure();
        switch (result.status()) {
            case FAILED -> {
                if (failure != null) {
                    reportedFailures.add(failure.id());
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
     * until it is known whether the attempt is retried, a retried failure written as the node's error output, so that
     * the node finishes as it would have passed.
     */
    private void fail(@Nullable String scenario, String id, String parent, String name, @Nullable Failure failure,
                      String duration, boolean suite) {
        if (scenario != null && rerun.contains(scenario)) {
            held.putIfAbsent(scenario, new ArrayList<>());
        }
        emitIn(scenario, retried -> {
            if (!retried) {
                anyTestFailed = true;
                // a suite's duration is its children's: IntelliJ refuses one given
                emit("testFailed", "nodeId", id, "parentNodeId", parent, "name", name,
                        "message", messageOf(failure), "details", stackTraceOf(failure),
                        "duration", suite ? "" : duration);
            } else {
                // its output, not its state: a node's state ranks above its children's passing, and the scenario is
                // as its last attempt is
                String trace = stackTraceOf(failure);
                emit("testStdErr", "nodeId", id, "out", "Retried after: " + messageOf(failure) + "\n"
                        + (trace.isEmpty() || trace.endsWith("\n") ? trace : trace + "\n"));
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
    private String ensureStarted(String descriptorId, @Nullable PlanNode fallback) {
        if (ROOT_NODE_ID.equals(descriptorId)) {
            return ROOT_NODE_ID;
        }
        String id = display(descriptorId);
        PlanNode node = nodesById.get(descriptorId);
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
        String name = node.displayName();
        String location = locationHint(node);
        String metainfo = node.kind().name().toLowerCase(Locale.ROOT);
        if (node.leaf()) {
            emitIn(scenarioOf(descriptorId), retried -> emit("testStarted", "nodeId", id, "parentNodeId", parent,
                    "name", name, "captureStandardOutput", "false", "locationHint", location, "metainfo", metainfo));
        } else {
            if (node.kind() == Kind.SCENARIO && node.policies().stream().anyMatch(PlanPolicy::reruns)) {
                rerun.add(id);
            }
            emit("testSuiteStarted", "nodeId", id, "parentNodeId", parent, "name", name, "locationHint", location,
                    "metainfo", metainfo);
        }
        return id;
    }

    /** The node whose arounds an around of {@code node} is among: the root for the run's. */
    private static String ownerOf(PlanNode node) {
        return node.kind() == Kind.RUN ? ROOT_NODE_ID : node.id();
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
            PlanNode node = nodesById.get(current);
            if (node != null && node.kind() == Kind.SCENARIO) {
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

    /**
     * Reports what failed in a container that none of its nodes did: its own failure, unless it is or wraps one already
     * reported, and what failed closing it, which the engine adds to that failure as suppressed. On a node as one
     * failure of the node, the first's message, all their stack traces as details; on the root, which is no node of
     * the tree, as messages.
     */
    private void emitUnreportedFailure(String nodeId, String name, @Nullable Failure failure,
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
        List<Failure> unreported = new ArrayList<>();
        String cause = failure.causeId();
        boolean causedByReportedTest = reportedFailures.contains(failure.id())
                || (cause != null && reportedFailures.contains(cause));
        if (!causedByReportedTest && reportedFailures.add(failure.id())) {
            unreported.add(failure);
        }
        for (Failure suppressed : failure.suppressed()) {
            if (reportedFailures.add(suppressed.id())) {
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
                unreported.forEach(each -> suppressed.append(stackTraceOf(each)));
                details = suppressed.toString();
            }
            failSuite(nodeId, name, messageOf(unreported.get(0), fallbackMessage), details);
            return;
        }
        for (Failure each : unreported) {
            emit("message",
                    "nodeId", nodeId,
                    "text", messageOf(each, fallbackMessage),
                    "errorDetails", stackTraceOf(each),
                    "status", "ERROR");
        }
    }

    private void failSuite(String id, String name, String message, String details) {
        anyTestFailed = true;
        emit("testFailed", "nodeId", id, "parentNodeId", startedParents.getOrDefault(id, ROOT_NODE_ID),
                "name", name, "message", message, "details", details);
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
