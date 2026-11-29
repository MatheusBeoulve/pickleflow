package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Lifecycle events emitted while executing Extended Gherkin specifications.
 */
public sealed interface SpecificationEvent extends Event
        permits SpecificationEvent.SuiteStarted,
                SpecificationEvent.SuiteFinished,
                SpecificationEvent.FeatureStarted,
                SpecificationEvent.FeatureFinished,
                SpecificationEvent.ScenarioStarted,
                SpecificationEvent.ScenarioFinished,
                SpecificationEvent.StepStarted,
                SpecificationEvent.StepFinished {

    /**
     * Emitted before a specification suite begins executing.
     *
     * @param timestamp event instant
     * @param suite     suite name
     * @param features  features included in the suite
     */
    record SuiteStarted(
            Instant timestamp,
            String suite,
            List<Feature> features
    ) implements SpecificationEvent {

        public SuiteStarted {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(suite, "suite");
            features = Objects.requireNonNull(features, "features").isEmpty() ? List.of() : List.copyOf(features);
        }
    }

    /**
     * Emitted after a specification suite finishes executing. Its status covers the suite's own middlewares only;
     * scenario outcomes are reported by {@link ScenarioFinished}.
     *
     * @param timestamp event instant
     * @param suite     suite name
     * @param features  features included in the suite
     * @param status    outcome of the suite's own middlewares
     * @param duration  elapsed execution duration
     * @param failure   failure cause, or {@code null} when not failed
     */
    record SuiteFinished(
            Instant timestamp,
            String suite,
            List<Feature> features,
            Status status,
            Duration duration,
            @Nullable Throwable failure
    ) implements SpecificationEvent {

        public SuiteFinished {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(suite, "suite");
            features = Objects.requireNonNull(features, "features").isEmpty() ? List.of() : List.copyOf(features);
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
        }
    }

    /**
     * Emitted before a {@link Feature} begins executing.
     *
     * @param timestamp event instant
     * @param feature   target feature
     */
    record FeatureStarted(Instant timestamp, Feature feature) implements SpecificationEvent {

        public FeatureStarted {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
        }
    }

    /**
     * Emitted after a {@link Feature} finishes executing. Its status covers the feature's own middlewares only;
     * scenario outcomes are reported by {@link ScenarioFinished}.
     *
     * @param timestamp event instant
     * @param feature   target feature
     * @param status    outcome of the feature's own middlewares
     * @param duration  elapsed execution duration
     * @param failure   failure cause, or {@code null} when not failed
     */
    record FeatureFinished(
            Instant timestamp,
            Feature feature,
            Status status,
            Duration duration,
            @Nullable Throwable failure
    ) implements SpecificationEvent {

        public FeatureFinished {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
        }
    }

    /**
     * Emitted before a {@link Scenario} begins executing.
     *
     * @param timestamp event instant
     * @param feature   enclosing feature
     * @param rule      enclosing rule, or {@code null} if top-level
     * @param scenario  target scenario
     */
    record ScenarioStarted(
            Instant timestamp,
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario
    ) implements SpecificationEvent {

        public ScenarioStarted {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(scenario, "scenario");
        }
    }

    /**
     * Emitted after a {@link Scenario} finishes executing.
     *
     * @param timestamp event instant
     * @param feature   enclosing feature
     * @param rule      enclosing rule, or {@code null} if top-level
     * @param scenario  target scenario
     * @param status    terminal scenario outcome
     * @param duration  elapsed execution duration
     * @param failure   failure cause, or {@code null} when not failed
     */
    record ScenarioFinished(
            Instant timestamp,
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            Status status,
            Duration duration,
            @Nullable Throwable failure
    ) implements SpecificationEvent {

        public ScenarioFinished {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(scenario, "scenario");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
        }
    }

    /**
     * Emitted before a {@link StepNode} begins executing.
     *
     * @param timestamp event instant
     * @param feature   enclosing feature
     * @param rule      enclosing rule, or {@code null} if top-level
     * @param scenario  enclosing scenario
     * @param step      target step
     */
    record StepStarted(
            Instant timestamp,
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            StepNode step
    ) implements SpecificationEvent {

        public StepStarted {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(scenario, "scenario");
            Objects.requireNonNull(step, "step");
        }
    }

    /**
     * Emitted after a {@link StepNode} finishes executing.
     *
     * @param timestamp event instant
     * @param feature   enclosing feature
     * @param rule      enclosing rule, or {@code null} if top-level
     * @param scenario  enclosing scenario
     * @param step      target step
     * @param status    terminal step outcome
     * @param duration  elapsed execution duration
     * @param failure   failure cause, or {@code null} when not failed
     */
    record StepFinished(
            Instant timestamp,
            Feature feature,
            @Nullable Rule rule,
            Scenario scenario,
            StepNode step,
            Status status,
            Duration duration,
            @Nullable Throwable failure
    ) implements SpecificationEvent {

        public StepFinished {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(scenario, "scenario");
            Objects.requireNonNull(step, "step");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(duration, "duration");
        }
    }
}
