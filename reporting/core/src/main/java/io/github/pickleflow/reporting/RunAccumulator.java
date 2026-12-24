package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.AroundFinished;
import io.github.pickleflow.interchange.events.AroundStarted;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Gathers one run's events, from any thread, into the {@link RunSnapshot} of the run.
 *
 * @since 0.1.0
 */
public final class RunAccumulator {

    private final ConcurrentMap<String, NodeCompleted> completedById = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, List<NodeFinished>> finishedById = new ConcurrentHashMap<>();
    private final AtomicReference<@Nullable PlanNode> runNode = new AtomicReference<>();
    private final AtomicReference<@Nullable Instant> startedAt = new AtomicReference<>();

    /**
     * Creates an empty accumulator.
     */
    public RunAccumulator() {
        // events arrive through record
    }

    /**
     * @param event what happened in the run
     */
    public void record(RunEvent event) {
        Objects.requireNonNull(event, "event");
        switch (event) {
            case Plan plan -> {
                runNode.compareAndSet(null, plan.root());
                started(plan.at());
            }
            case NodeStarted started -> started(started.at());
            case AroundStarted ignored -> {
                // arounds are not part of the snapshot: their node's attempts carry their outcome
            }
            case AroundFinished ignored -> {
                // as above
            }
            case NodeFinished finished -> finishedById
                    .computeIfAbsent(finished.node(), ignored -> Collections.synchronizedList(new ArrayList<>()))
                    .add(finished);
            case NodeCompleted completed -> completedById.put(completed.node(), completed);
        }
    }

    private void started(Instant at) {
        startedAt.updateAndGet(existing -> existing == null || at.isBefore(existing) ? at : existing);
    }

    /**
     * @return the run as recorded so far, unless its plan was not
     */
    public Optional<RunSnapshot> snapshot() {
        PlanNode root = runNode.get();
        if (root == null) {
            return Optional.empty();
        }
        NodeCompleted completedRun = completedById.get(root.id());

        Outcome rawRunResult = completedRun != null
                ? completedRun.outcome()
                : new Outcome(Status.PASSED, Duration.ZERO, null);
        Instant finishedAt = completedRun != null ? completedRun.at() : null;

        Map<Status, Integer> totalCounts = emptyCounts();
        List<RunSnapshot.FeatureSnapshot> features = new ArrayList<>();
        List<RunSnapshot.FailureSnapshot> failures = new ArrayList<>();

        for (PlanNode child : root.children()) {
            RunSnapshot.FeatureSnapshot feature = buildFeature(child, failures);
            features.add(feature);
            mergeCounts(totalCounts, feature.counts());
        }

        Status effectiveRunStatus = effectiveRunStatus(rawRunResult.status(), totalCounts, features);
        Outcome effectiveRunResult = effectiveRunResult(rawRunResult, effectiveRunStatus, failures);
        RunSnapshot.Counts counts = toCounts(totalCounts);

        return Optional.of(new RunSnapshot(
                root,
                root.displayName(),
                effectiveRunStatus,
                effectiveRunResult,
                startedAt.get(),
                finishedAt,
                counts,
                features,
                failures));
    }

    private RunSnapshot.FeatureSnapshot buildFeature(PlanNode node, List<RunSnapshot.FailureSnapshot> failures) {
        NodeCompleted featureCompleted = completedById.get(node.id());
        Status reportedStatus = featureCompleted != null ? featureCompleted.outcome().status() : Status.SKIPPED;
        Duration featureDuration = featureCompleted != null ? featureCompleted.outcome().duration() : Duration.ZERO;
        Failure featureFailure = featureCompleted != null ? featureCompleted.outcome().failure() : null;
        String featureName = node.displayName();

        if (node.leaf()) {
            Map<Status, Integer> leafCounts = emptyCounts();
            leafCounts.merge(reportedStatus, 1, Integer::sum);
            if (featureFailure != null) {
                failures.add(featureFailureSnapshot(featureName, reportedStatus, featureFailure));
            }
            return new RunSnapshot.FeatureSnapshot(
                    node, featureName, reportedStatus, featureDuration, true, featureFailure,
                    toCounts(leafCounts), List.of());
        }

        int failuresBefore = failures.size();
        Map<Status, Integer> featureCounts = emptyCounts();
        List<RunSnapshot.ScenarioSnapshot> scenarios = new ArrayList<>();
        boolean childContainerFailed = collectScenarios(node, featureName, scenarios, featureCounts, failures);

        if (featureFailure != null && !alreadyRecorded(featureFailure, failures, failuresBefore)) {
            failures.add(featureFailureSnapshot(featureName, reportedStatus, featureFailure));
        }

        Status effectiveFeatureStatus = childContainerFailed
                ? Status.FAILED
                : effectiveStatus(reportedStatus, featureCounts);
        return new RunSnapshot.FeatureSnapshot(
                node, featureName, effectiveFeatureStatus, featureDuration, false, featureFailure,
                toCounts(featureCounts), scenarios);
    }

    /** The failure of a feature's own work, such as its arounds, as the report lists it. */
    private static RunSnapshot.FailureSnapshot featureFailureSnapshot(String featureName, Status status,
                                                                      Failure failure) {
        return new RunSnapshot.FailureSnapshot(featureName, status, failure.message(), failure);
    }

    private static boolean alreadyRecorded(Failure failure, List<RunSnapshot.FailureSnapshot> failures, int fromIndex) {
        String cause = failure.causeId();
        for (int i = fromIndex; i < failures.size(); i++) {
            Failure recorded = failures.get(i).failure();
            if (recorded != null && (recorded.id().equals(failure.id()) || recorded.id().equals(cause))) {
                return true;
            }
        }
        return false;
    }

    private boolean collectScenarios(PlanNode node,
                                     String featureName,
                                     List<RunSnapshot.ScenarioSnapshot> scenarios,
                                     Map<Status, Integer> counts,
                                     List<RunSnapshot.FailureSnapshot> failures) {
        if (node.kind() == Kind.SCENARIO) {
            NodeCompleted completed = completedById.get(node.id());
            Status status = completed != null ? completed.outcome().status() : Status.SKIPPED;
            Duration duration = completed != null ? completed.outcome().duration() : Duration.ZERO;
            Failure failure = completed != null ? completed.outcome().failure() : null;
            List<Outcome> attemptResults = attemptResultsFor(node.id());
            int attempts = completed != null ? completed.attempts() : attemptResults.size();
            String scenarioName = node.displayName();

            counts.merge(status, 1, Integer::sum);
            scenarios.add(new RunSnapshot.ScenarioSnapshot(
                    node, featureName, scenarioName, status, duration, attempts, attemptResults, failure));
            if (failure != null) {
                failures.add(new RunSnapshot.FailureSnapshot(
                        scenarioName, status, failure.message(), failure));
            }
            return status == Status.FAILED;
        }
        boolean childFailed = false;
        if (!node.leaf()) {
            for (PlanNode child : node.children()) {
                if (collectScenarios(child, featureName, scenarios, counts, failures)) {
                    childFailed = true;
                }
            }
            if (!childFailed && node.kind() != Kind.FEATURE) {
                NodeCompleted completed = completedById.get(node.id());
                if (completed != null && completed.outcome().status() == Status.FAILED) {
                    Failure failure = completed.outcome().failure();
                    failures.add(new RunSnapshot.FailureSnapshot(
                            node.displayName(),
                            Status.FAILED,
                            failure != null ? failure.message() : "Failed",
                            failure));
                    childFailed = true;
                }
            }
        }
        return childFailed;
    }

    private List<Outcome> attemptResultsFor(String nodeId) {
        List<NodeFinished> recorded = finishedById.get(nodeId);
        if (recorded == null) {
            return List.of();
        }
        List<NodeFinished> copy;
        synchronized (recorded) {
            copy = new ArrayList<>(recorded);
        }
        copy.sort(Comparator.comparingInt(NodeFinished::attempt));
        List<Outcome> results = new ArrayList<>(copy.size());
        for (NodeFinished finished : copy) {
            results.add(finished.outcome());
        }
        return results;
    }

    private static Outcome effectiveRunResult(Outcome raw,
                                             Status effectiveStatus,
                                             List<RunSnapshot.FailureSnapshot> failures) {
        if (effectiveStatus == raw.status()) {
            return raw;
        }
        Failure cause = raw.failure();
        if (cause == null) {
            for (RunSnapshot.FailureSnapshot failure : failures) {
                if (failure.status() == effectiveStatus && failure.failure() != null) {
                    cause = failure.failure();
                    break;
                }
            }
        }
        return new Outcome(effectiveStatus, raw.duration(), cause);
    }

    private static Status effectiveRunStatus(Status reported,
                                               Map<Status, Integer> counts,
                                               List<RunSnapshot.FeatureSnapshot> features) {
        Status base = effectiveStatus(reported, counts);
        if (base == Status.FAILED) {
            return Status.FAILED;
        }
        boolean anyPending = base == Status.PENDING;
        for (RunSnapshot.FeatureSnapshot feature : features) {
            if (feature.status() == Status.FAILED) {
                return Status.FAILED;
            }
            if (feature.status() == Status.PENDING) {
                anyPending = true;
            }
        }
        return anyPending ? Status.PENDING : base;
    }

    private static Status effectiveStatus(Status reported, Map<Status, Integer> counts) {
        if (reported == Status.FAILED || counts.getOrDefault(Status.FAILED, 0) > 0) {
            return Status.FAILED;
        }
        if (reported == Status.PENDING || counts.getOrDefault(Status.PENDING, 0) > 0) {
            return Status.PENDING;
        }
        return reported;
    }

    private static Map<Status, Integer> emptyCounts() {
        Map<Status, Integer> counts = new EnumMap<>(Status.class);
        for (Status status : Status.values()) {
            counts.put(status, 0);
        }
        return counts;
    }

    private static void mergeCounts(Map<Status, Integer> target, RunSnapshot.Counts source) {
        target.merge(Status.PASSED, source.passed(), Integer::sum);
        target.merge(Status.FAILED, source.failed(), Integer::sum);
        target.merge(Status.PENDING, source.pending(), Integer::sum);
        target.merge(Status.SKIPPED, source.skipped(), Integer::sum);
    }

    private static RunSnapshot.Counts toCounts(Map<Status, Integer> counts) {
        return new RunSnapshot.Counts(
                counts.getOrDefault(Status.PASSED, 0),
                counts.getOrDefault(Status.FAILED, 0),
                counts.getOrDefault(Status.PENDING, 0),
                counts.getOrDefault(Status.SKIPPED, 0));
    }
}
