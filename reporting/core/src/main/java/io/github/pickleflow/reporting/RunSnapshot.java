package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A completed run, as its reports sum it up: each feature and its scenarios, their counts, and what failed.
 *
 * <p>A status is effective: a node that reported passing while one of its scenarios failed is failed, and one with a
 * pending scenario is pending.</p>
 *
 * @param node       the run's node
 * @param name       the run's name
 * @param status     how the run ended, in effect
 * @param outcome    how the run ended, its status the effective one
 * @param startedAt  when the run started, or {@code null} when not known
 * @param finishedAt when the run completed, or {@code null} when it did not
 * @param counts     its scenarios, by status
 * @param features   its features, in the order the run holds them
 * @param failures   what failed or is pending, in the order of the tree
 * @since 0.1.0
 */
public record RunSnapshot(PlanNode node, String name, Status status, Outcome outcome, @Nullable Instant startedAt,
                          @Nullable Instant finishedAt, Counts counts, List<FeatureSnapshot> features,
                          List<FailureSnapshot> failures) {

    /**
     * @throws NullPointerException if a component but the times is {@code null}
     */
    public RunSnapshot {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(counts, "counts");
        features = List.copyOf(features);
        failures = List.copyOf(failures);
    }

    /**
     * Scenarios, by status.
     *
     * @param passed  how many passed
     * @param failed  how many failed
     * @param pending how many are pending
     * @param skipped how many did not run
     * @since 0.1.0
     */
    public record Counts(int passed, int failed, int pending, int skipped) {

        /**
         * @return how many there are in all
         */
        public int total() {
            return passed + failed + pending + skipped;
        }
    }

    /**
     * A feature of the run.
     *
     * @param node       its node
     * @param name       its name
     * @param status     how it ended, in effect
     * @param duration   how long it took
     * @param brokenLeaf whether it could not run at all, so it has no scenarios
     * @param failure    its own failure, or {@code null}
     * @param counts     its scenarios, by status
     * @param scenarios  its scenarios, those in its rules and outlines included, in order
     * @since 0.1.0
     */
    public record FeatureSnapshot(PlanNode node, String name, Status status, Duration duration, boolean brokenLeaf,
                                  @Nullable Failure failure, Counts counts, List<ScenarioSnapshot> scenarios) {

        /**
         * @throws NullPointerException if a component but {@code failure} is {@code null}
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
     * A scenario of the run.
     *
     * @param node            its node
     * @param featureName     the name of the feature it is in
     * @param name            its name
     * @param status          how it ended
     * @param duration        how long it took, over all its attempts
     * @param attempts        how many times it ran
     * @param attemptOutcomes how each attempt ended, in order
     * @param failure         why it failed or is pending, or {@code null}
     * @since 0.1.0
     */
    public record ScenarioSnapshot(PlanNode node, String featureName, String name, Status status, Duration duration,
                                   int attempts, List<Outcome> attemptOutcomes, @Nullable Failure failure) {

        /**
         * @throws NullPointerException if a component but {@code failure} is {@code null}
         */
        public ScenarioSnapshot {
            Objects.requireNonNull(node, "node");
            Objects.requireNonNull(featureName, "featureName");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
            attemptOutcomes = List.copyOf(attemptOutcomes);
        }
    }

    /**
     * Something of the run that failed or is pending.
     *
     * @param label   the name of what failed
     * @param status  how it ended
     * @param message what went wrong, or {@code null}
     * @param failure the failure, or {@code null} when not known
     * @since 0.1.0
     */
    public record FailureSnapshot(String label, Status status, @Nullable String message, @Nullable Failure failure) {

        /**
         * @throws NullPointerException if {@code label} or {@code status} is {@code null}
         */
        public FailureSnapshot {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(status, "status");
        }
    }
}
