package io.pickleflow.reporting.api;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Finished;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunAccumulatorTest {

    @Test
    void accumulatesRetriesBrokenFeatureLeavesEffectiveStatusesAndResolvedNames() {
        Resolver resolver = new Resolver() {
            @Override
            public String text(String raw) {
                if ("${suite}".equals(raw)) {
                    return "Nightly";
                }
                if ("${featureName}".equals(raw)) {
                    return "Payments";
                }
                if ("${scenarioName}".equals(raw)) {
                    return "Retryable charge";
                }
                throw new IllegalStateException("unresolved: " + raw);
            }

            @Override
            public Object value(String raw) {
                return text(raw);
            }
        };
        RunAccumulator accumulator = new RunAccumulator(resolver);

        Leaf retriedScenario = scenario("s1", "${scenarioName}");
        Leaf failingScenario = scenario("s2", "${missing.var}");
        Container feature1 = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "${featureName}"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(retriedScenario, failingScenario));
        Leaf brokenFeature = new Leaf(
                descriptor("broken.feature", Descriptor.Kind.FEATURE, ""),
                List.of(), List.of(), List.of(), lifetime -> { });
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "${suite}"),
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
        assertThat(snapshot.status()).isEqualTo(Status.FAILED);
        assertThat(snapshot.result().status()).isEqualTo(Status.FAILED);
        assertThat(snapshot.startedAt()).isEqualTo(t0);
        assertThat(snapshot.finishedAt()).isEqualTo(t2);
        assertThat(snapshot.counts()).isEqualTo(new RunSnapshot.Counts(1, 1, 1, 0));
        assertThat(snapshot.counts().total()).isEqualTo(3);

        assertThat(snapshot.features()).hasSize(2);
        RunSnapshot.FeatureSnapshot firstFeature = snapshot.features().get(0);
        assertThat(firstFeature.name()).isEqualTo("Payments");
        assertThat(firstFeature.status()).isEqualTo(Status.PENDING);
        assertThat(firstFeature.brokenLeaf()).isFalse();
        assertThat(firstFeature.scenarios()).hasSize(2);

        RunSnapshot.ScenarioSnapshot retried = firstFeature.scenarios().get(0);
        assertThat(retried.name()).isEqualTo("Retryable charge");
        assertThat(retried.attempts()).isEqualTo(2);
        assertThat(retried.attemptResults()).hasSize(2);
        assertThat(retried.attemptResults().get(0).status()).isEqualTo(Status.FAILED);
        assertThat(retried.attemptResults().get(1).status()).isEqualTo(Status.PASSED);

        RunSnapshot.ScenarioSnapshot pending = firstFeature.scenarios().get(1);
        assertThat(pending.name()).isEqualTo("${missing.var}");
        assertThat(pending.status()).isEqualTo(Status.PENDING);

        RunSnapshot.FeatureSnapshot broken = snapshot.features().get(1);
        assertThat(broken.name()).isEqualTo("broken.feature");
        assertThat(broken.brokenLeaf()).isTrue();
        assertThat(broken.status()).isEqualTo(Status.FAILED);

        assertThat(snapshot.failures())
                .extracting(RunSnapshot.FailureSnapshot::label, RunSnapshot.FailureSnapshot::status)
                .containsExactly(
                        Tuple.tuple("${missing.var}", Status.PENDING),
                        Tuple.tuple("broken.feature", Status.FAILED));
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> { });
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }
}
