package io.github.pickleflow.reporting.api;

import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable summary snapshot of a PickleFlow run built by {@link RunAccumulator}.
 *
 * @param node       run root node
 * @param name       resolved run name
 * @param status     effective run status accounting for child outcomes
 * @param result     effective run result
 * @param startedAt  earliest observed start timestamp, or {@code null} if none observed
 * @param finishedAt run completion timestamp, or {@code null} if run did not complete
 * @param counts     aggregated scenario/broken-feature counts
 * @param features   feature summaries in execution tree order
 * @param failures   flat list of failed and pending entries in tree order
 */
public record RunSnapshot(
        Node node,
        String name,
        Status status,
        Result result,
        @Nullable Instant startedAt,
        @Nullable Instant finishedAt,
        Counts counts,
        List<FeatureSnapshot> features,
        List<FailureSnapshot> failures) {

    /**
     * Validates and defensively copies snapshot collections.
     */
    public RunSnapshot {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(counts, "counts");
        features = List.copyOf(features);
        failures = List.copyOf(failures);
    }

    /**
     * Aggregated outcome counts.
     *
     * @param passed  number of passed items
     * @param failed  number of failed items
     * @param pending number of pending items
     * @param skipped number of skipped items
     */
    public record Counts(int passed, int failed, int pending, int skipped) {

        /**
         * Returns the total number of counted items across all statuses.
         *
         * @return total count
         */
        public int total() {
            return passed + failed + pending + skipped;
        }
    }

    /**
     * Immutable summary of a single feature node.
     *
     * @param node       feature node
     * @param name       resolved feature name
     * @param status     effective feature status
     * @param duration   reported feature duration
     * @param brokenLeaf {@code true} if the feature is a failing leaf (e.g. parse or binding failure)
     * @param failure    feature-level failure if present
     * @param counts     scenario (or broken leaf) counts for this feature
     * @param scenarios  scenarios in this feature
     */
    public record FeatureSnapshot(
            Node node,
            String name,
            Status status,
            Duration duration,
            boolean brokenLeaf,
            @Nullable Throwable failure,
            Counts counts,
            List<ScenarioSnapshot> scenarios) {

        /**
         * Validates and defensively copies feature scenarios.
         */
        public FeatureSnapshot {
            Objects.requireNonNull(node, "node");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
            Objects.requireNonNull(counts, "counts");
            scenarios = List.copyOf(scenarios);
        }
    }

    /**
     * Immutable summary of a single scenario node, including all attempt results.
     *
     * @param node           scenario node
     * @param featureName    resolved owning feature name
     * @param name           resolved scenario name
     * @param status         final scenario status
     * @param duration       final scenario duration
     * @param attempts       number of attempts executed
     * @param attemptResults results of individual attempts in attempt order
     * @param failure        final failure if failed or pending
     */
    public record ScenarioSnapshot(
            Node node,
            String featureName,
            String name,
            Status status,
            Duration duration,
            int attempts,
            List<Result> attemptResults,
            @Nullable Throwable failure) {

        /**
         * Validates and defensively copies attempt results.
         */
        public ScenarioSnapshot {
            Objects.requireNonNull(node, "node");
            Objects.requireNonNull(featureName, "featureName");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
            attemptResults = List.copyOf(attemptResults);
        }
    }

    /**
     * Summary of a failed or pending entry.
     *
     * @param label   resolved node label
     * @param status  node status
     * @param message failure message, if any
     * @param failure underlying throwable, if any
     */
    public record FailureSnapshot(
            String label,
            Status status,
            @Nullable String message,
            @Nullable Throwable failure) {

        /**
         * Validates required failure fields.
         */
        public FailureSnapshot {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(status, "status");
        }
    }
}
