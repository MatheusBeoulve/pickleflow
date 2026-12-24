package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.RunSnapshot;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunAccumulatorTest {

    @Test
    void accumulatesRetriesBrokenFeatureLeavesEffectiveStatusesAndNames() {
        Sessions.Recorder accumulator = Sessions.recorder();

        Leaf retriedScenario = scenario("s1", "Retryable charge");
        Leaf failingScenario = scenario("s2", "Pending charge");
        Container feature1 = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Payments"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(retriedScenario, failingScenario));
        Leaf brokenFeature = new Leaf(
                descriptor("broken.feature", Descriptor.Kind.FEATURE, ""),
                List.of(), List.of(), List.of(), lifetime -> { });
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "Nightly"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature1, brokenFeature));

        Instant t0 = Instant.parse("2026-01-01T10:00:00Z");
        Instant t1 = t0.plusMillis(10);
        Instant t2 = t0.plusMillis(50);

        accumulator.record(new Started(run, 1, t0));
        accumulator.record(new Finished(retriedScenario, 1,
                new Result(Status.FAILED, new AssertionError("transient"), Duration.ofMillis(5)), t1));
        accumulator.record(new Finished(retriedScenario, 2,
                new Result(Status.PASSED, null, Duration.ofMillis(7)), t1.plusMillis(10)));
        accumulator.record(new Completed(retriedScenario, 2,
                new Result(Status.PASSED, null, Duration.ofMillis(12)), t1.plusMillis(10)));
        accumulator.record(new Completed(failingScenario, 1,
                new Result(Status.PENDING, new PendingException("not ready"), Duration.ofMillis(2)), t1.plusMillis(15)));
        accumulator.record(new Completed(feature1, 1, new Result(Status.PASSED, null, Duration.ofMillis(20)), t2));
        accumulator.record(new Completed(brokenFeature, 1,
                new Result(Status.FAILED, new AssertionError("parse error"), Duration.ofMillis(1)), t2));
        accumulator.record(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(50)), t2));

        RunSnapshot snapshot = accumulator.snapshot().orElseThrow();
        assertThat(snapshot.name()).isEqualTo("Nightly");
        assertThat(snapshot.status().name()).isEqualTo("FAILED");
        assertThat(snapshot.outcome().status().name()).isEqualTo("FAILED");
        assertThat(snapshot.startedAt()).isEqualTo(t0);
        assertThat(snapshot.finishedAt()).isEqualTo(t2);
        assertThat(snapshot.counts()).isEqualTo(new RunSnapshot.Counts(1, 1, 1, 0));
        assertThat(snapshot.counts().total()).isEqualTo(3);

        assertThat(snapshot.features()).hasSize(2);
        RunSnapshot.FeatureSnapshot firstFeature = snapshot.features().get(0);
        assertThat(firstFeature.name()).isEqualTo("Payments");
        assertThat(firstFeature.status().name()).isEqualTo("PENDING");
        assertThat(firstFeature.brokenLeaf()).isFalse();
        assertThat(firstFeature.scenarios()).hasSize(2);

        RunSnapshot.ScenarioSnapshot retried = firstFeature.scenarios().get(0);
        assertThat(retried.name()).isEqualTo("Retryable charge");
        assertThat(retried.attempts()).isEqualTo(2);
        assertThat(retried.attemptOutcomes()).hasSize(2);
        assertThat(retried.attemptOutcomes().get(0).status().name()).isEqualTo("FAILED");
        assertThat(retried.attemptOutcomes().get(1).status().name()).isEqualTo("PASSED");

        RunSnapshot.ScenarioSnapshot pending = firstFeature.scenarios().get(1);
        assertThat(pending.name()).isEqualTo("Pending charge");
        assertThat(pending.status().name()).isEqualTo("PENDING");

        RunSnapshot.FeatureSnapshot broken = snapshot.features().get(1);
        assertThat(broken.name()).isEqualTo("broken.feature");
        assertThat(broken.brokenLeaf()).isTrue();
        assertThat(broken.status().name()).isEqualTo("FAILED");

        assertThat(snapshot.failures())
                .extracting(RunSnapshot.FailureSnapshot::label, failure -> failure.status().name())
                .containsExactly(
                        Tuple.tuple("Pending charge", "PENDING"),
                        Tuple.tuple("broken.feature", "FAILED"));
    }

    @Test
    void handlesEmptyRunOutOfOrderTimestampsSkippedScenariosAndFeatureLevelFailures() {
        Sessions.Recorder empty = Sessions.recorder();
        assertThat(empty.snapshot()).isEmpty();

        Sessions.Recorder acc = Sessions.recorder();

        Leaf skipped = scenario("s1", "Skipped scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Failing hook feature"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skipped));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant later = Instant.parse("2026-01-01T10:00:05Z");
        Instant earlier = Instant.parse("2026-01-01T10:00:01Z");
        acc.record(new Started(feature, 1, later));
        acc.record(new Started(run, 1, earlier));
        acc.record(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature-hook-failed"), Duration.ofMillis(3)), later));
        acc.record(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(4)), later));

        RunSnapshot snapshot = acc.snapshot().orElseThrow();
        assertThat(snapshot.startedAt()).isEqualTo(earlier);
        assertThat(snapshot.status().name()).isEqualTo("FAILED");
        assertThat(snapshot.outcome().status().name()).isEqualTo("FAILED");
        assertThat(snapshot.features().get(0).status().name()).isEqualTo("FAILED");
        assertThat(snapshot.counts()).isEqualTo(new RunSnapshot.Counts(0, 0, 0, 1));
        assertThat(snapshot.features().get(0).scenarios().get(0).status().name()).isEqualTo("SKIPPED");
        assertThat(snapshot.failures())
                .extracting(RunSnapshot.FailureSnapshot::label, RunSnapshot.FailureSnapshot::message)
                .containsExactly(Tuple.tuple("Failing hook feature", "feature-hook-failed"));
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> { });
    }

    @Test
    void namesEveryNodeAsWritten() {
        Sessions.Recorder accumulator = Sessions.recorder();
        Leaf scenario = scenario("s1", "Raw scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Raw feature"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "Raw run"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));
        Instant now = Instant.parse("2026-01-01T10:00:00Z");
        accumulator.record(new Completed(scenario, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(2)), now));
        accumulator.record(new Completed(feature, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(3)), now));
        accumulator.record(new Completed(run, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(4)), now));

        RunSnapshot snapshot = accumulator.snapshot().orElseThrow();
        assertThat(snapshot.name()).isEqualTo("Raw run");
        assertThat(snapshot.features().get(0).name()).isEqualTo("Raw feature");
        assertThat(snapshot.features().get(0).scenarios().get(0).name()).isEqualTo("Raw scenario");
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }

    @Test
    void recordsRuleFailuresAndFeatureFailuresAlongsidePendingScenarios() {
        Sessions.Recorder acc = Sessions.recorder();
        Leaf pendingScenario = scenario("s1", "Pending");
        Leaf skippedScenario = scenario("s2", "Skipped");
        Container rule = new Container(
                descriptor("r1", Descriptor.Kind.RULE, "Broken rule"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skippedScenario));
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Feature with pending and failures"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(pendingScenario, rule));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "Run"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant now = Instant.parse("2026-01-01T10:00:00Z");
        acc.record(new Started(run, 1, now));
        acc.record(new Completed(pendingScenario, 1,
                new Result(Status.PENDING, new PendingException("todo"), Duration.ofMillis(1)), now));
        acc.record(new Completed(skippedScenario, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));
        acc.record(new Completed(rule, 1,
                new Result(Status.FAILED, new AssertionError("rule-boom"), Duration.ofMillis(2)), now));
        acc.record(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature-boom"), Duration.ofMillis(3)), now));
        acc.record(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(5)), now));

        RunSnapshot snapshot = acc.snapshot().orElseThrow();
        assertThat(snapshot.features().get(0).status().name()).isEqualTo("FAILED");
        assertThat(snapshot.failures())
                .extracting(RunSnapshot.FailureSnapshot::label)
                .contains("Broken rule", "Feature with pending and failures");
    }
}
