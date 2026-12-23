package io.github.pickleflow.reporting.api;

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
 * Thread-safe, per-run event accumulator producing an immutable {@link RunSnapshot}.
 *
 * <p>Can be used either via {@link ReportSessions#onComplete} in a {@link Reporter}, or directly inside a
 * project-local {@code @Observer} class.</p>
 */
public final class RunAccumulator {

    private final ConcurrentMap<String, Completed> completedById = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, List<Finished>> finishedById = new ConcurrentHashMap<>();
    private final AtomicReference<@Nullable Node> runNode = new AtomicReference<>();
    private final AtomicReference<@Nullable Instant> startedAt = new AtomicReference<>();
    private final AtomicReference<@Nullable Completed> runCompleted = new AtomicReference<>();

    /**
     * Creates an empty accumulator.
     */
    public RunAccumulator() {
        // events arrive through record
    }

    /**
     * Records a single execution {@link Event} safely across concurrent worker threads.
     *
     * @param event published run event
     */
    public void record(Event event) {
        Objects.requireNonNull(event, "event");
        switch (event) {
            case Started started -> {
                if (started.node().descriptor().kind() == Descriptor.Kind.RUN) {
                    runNode.compareAndSet(null, started.node());
                }
                startedAt.updateAndGet(existing -> existing == null || started.timestamp().isBefore(existing)
                        ? started.timestamp()
                        : existing);
            }
            case AroundStarted ignored -> {
                // arounds are not part of the snapshot: their node's attempts carry their outcome
            }
            case AroundFinished ignored -> {
                // as above
            }
            case Finished finished -> finishedById
                    .computeIfAbsent(finished.node().descriptor().id(),
                            ignored -> Collections.synchronizedList(new ArrayList<>()))
                    .add(finished);
            case Completed completed -> {
                completedById.put(completed.node().descriptor().id(), completed);
                if (completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                    runNode.compareAndSet(null, completed.node());
                    runCompleted.set(completed);
                }
            }
        }
    }

    /**
     * Builds an immutable {@link RunSnapshot} from all recorded events, or empty if no run node was observed.
     *
     * @return immutable snapshot if a run node was observed
     */
    public Optional<RunSnapshot> snapshot() {
        Completed completedRun = runCompleted.get();
        Node root = completedRun != null ? completedRun.node() : runNode.get();
        if (root == null) {
            return Optional.empty();
        }

        Result rawRunResult = completedRun != null
                ? completedRun.result()
                : new Result(Status.PASSED, null, Duration.ZERO);
        Instant finishedAt = completedRun != null ? completedRun.timestamp() : null;

        Map<Status, Integer> totalCounts = emptyCounts();
        List<RunSnapshot.FeatureSnapshot> features = new ArrayList<>();
        List<RunSnapshot.FailureSnapshot> failures = new ArrayList<>();

        if (root instanceof Container runContainer) {
            for (Node child : runContainer.children()) {
                RunSnapshot.FeatureSnapshot feature = buildFeature(child, failures);
                features.add(feature);
                mergeCounts(totalCounts, feature.counts());
            }
        }

        Status effectiveRunStatus = effectiveRunStatus(rawRunResult.status(), totalCounts, features);
        Result effectiveRunResult = effectiveRunResult(rawRunResult, effectiveRunStatus, failures);
        RunSnapshot.Counts counts = toCounts(totalCounts);

        return Optional.of(new RunSnapshot(
                root,
                RunIndex.displayName(root),
                effectiveRunStatus,
                effectiveRunResult,
                startedAt.get(),
                finishedAt,
                counts,
                features,
                failures));
    }

    private RunSnapshot.FeatureSnapshot buildFeature(Node node, List<RunSnapshot.FailureSnapshot> failures) {
        Descriptor descriptor = node.descriptor();
        Completed featureCompleted = completedById.get(descriptor.id());
        Status reportedStatus = featureCompleted != null ? featureCompleted.result().status() : Status.SKIPPED;
        Duration featureDuration = featureCompleted != null ? featureCompleted.result().duration() : Duration.ZERO;
        Throwable featureFailure = featureCompleted != null ? featureCompleted.result().failure() : null;
        String featureName = RunIndex.displayName(node);

        if (node instanceof Leaf) {
            Map<Status, Integer> leafCounts = emptyCounts();
            leafCounts.merge(reportedStatus, 1, Integer::sum);
            if (featureFailure != null) {
                failures.add(new RunSnapshot.FailureSnapshot(
                        featureName, reportedStatus, featureFailure.getMessage(), featureFailure));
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
            failures.add(new RunSnapshot.FailureSnapshot(
                    featureName, reportedStatus, featureFailure.getMessage(), featureFailure));
        }

        Status effectiveFeatureStatus = childContainerFailed
                ? Status.FAILED
                : effectiveStatus(reportedStatus, featureCounts);
        return new RunSnapshot.FeatureSnapshot(
                node, featureName, effectiveFeatureStatus, featureDuration, false, featureFailure,
                toCounts(featureCounts), scenarios);
    }

    private static boolean alreadyRecorded(Throwable failure, List<RunSnapshot.FailureSnapshot> failures, int fromIndex) {
        Throwable cause = failure.getCause();
        for (int i = fromIndex; i < failures.size(); i++) {
            Throwable recorded = failures.get(i).failure();
            if (Objects.equals(recorded, failure) || (cause != null && Objects.equals(recorded, cause))) {
                return true;
            }
        }
        return false;
    }

    private boolean collectScenarios(Node node,
                                     String featureName,
                                     List<RunSnapshot.ScenarioSnapshot> scenarios,
                                     Map<Status, Integer> counts,
                                     List<RunSnapshot.FailureSnapshot> failures) {
        Descriptor descriptor = node.descriptor();
        if (descriptor.kind() == Descriptor.Kind.SCENARIO) {
            Completed completed = completedById.get(descriptor.id());
            Status status = completed != null ? completed.result().status() : Status.SKIPPED;
            Duration duration = completed != null ? completed.result().duration() : Duration.ZERO;
            Throwable failure = completed != null ? completed.result().failure() : null;
            List<Result> attemptResults = attemptResultsFor(descriptor.id());
            int attempts = completed != null ? completed.attempts() : attemptResults.size();
            String scenarioName = RunIndex.displayName(node);

            counts.merge(status, 1, Integer::sum);
            scenarios.add(new RunSnapshot.ScenarioSnapshot(
                    node, featureName, scenarioName, status, duration, attempts, attemptResults, failure));
            if (failure != null) {
                failures.add(new RunSnapshot.FailureSnapshot(
                        scenarioName, status, failure.getMessage(), failure));
            }
            return status == Status.FAILED;
        }
        boolean childFailed = false;
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                if (collectScenarios(child, featureName, scenarios, counts, failures)) {
                    childFailed = true;
                }
            }
            if (!childFailed && descriptor.kind() != Descriptor.Kind.FEATURE) {
                Completed completed = completedById.get(descriptor.id());
                if (completed != null && completed.result().status() == Status.FAILED) {
                    Throwable failure = completed.result().failure();
                    failures.add(new RunSnapshot.FailureSnapshot(
                            RunIndex.displayName(node),
                            Status.FAILED,
                            failure != null ? failure.getMessage() : "Failed",
                            failure));
                    childFailed = true;
                }
            }
        }
        return childFailed;
    }

    private List<Result> attemptResultsFor(String nodeId) {
        List<Finished> recorded = finishedById.get(nodeId);
        if (recorded == null) {
            return List.of();
        }
        List<Finished> copy;
        synchronized (recorded) {
            copy = new ArrayList<>(recorded);
        }
        copy.sort(Comparator.comparingInt(Finished::attempt));
        List<Result> results = new ArrayList<>(copy.size());
        for (Finished finished : copy) {
            results.add(finished.result());
        }
        return results;
    }

    private static Result effectiveRunResult(Result raw,
                                             Status effectiveStatus,
                                             List<RunSnapshot.FailureSnapshot> failures) {
        if (effectiveStatus == raw.status()) {
            return raw;
        }
        Throwable cause = raw.failure();
        if (cause == null) {
            for (RunSnapshot.FailureSnapshot failure : failures) {
                if (failure.status() == effectiveStatus && failure.failure() != null) {
                    cause = failure.failure();
                    break;
                }
            }
        }
        return new Result(effectiveStatus, cause, raw.duration());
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
