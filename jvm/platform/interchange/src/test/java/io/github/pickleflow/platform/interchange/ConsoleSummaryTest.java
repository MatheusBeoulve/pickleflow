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
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What the console summary makes of a JVM run: names, statuses in effect, counts, and what failed. */
class ConsoleSummaryTest {

    @Test
    void sumsUpRetriesBrokenFeatureLeavesEffectiveStatusesAndNames() throws IOException {
        StringBuilder out = new StringBuilder();
        Sessions.Report accumulator = Sessions.console(out);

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

        accumulator.on(new Started(run, 1, t0));
        accumulator.on(new Finished(retriedScenario, 1,
                new Result(Status.FAILED, new AssertionError("transient"), Duration.ofMillis(5)), t1));
        accumulator.on(new Finished(retriedScenario, 2,
                new Result(Status.PASSED, null, Duration.ofMillis(7)), t1.plusMillis(10)));
        accumulator.on(new Completed(retriedScenario, 2,
                new Result(Status.PASSED, null, Duration.ofMillis(12)), t1.plusMillis(10)));
        accumulator.on(new Completed(failingScenario, 1,
                new Result(Status.PENDING, new PendingException("not ready"), Duration.ofMillis(2)), t1.plusMillis(15)));
        accumulator.on(new Completed(feature1, 1, new Result(Status.PASSED, null, Duration.ofMillis(20)), t2));
        accumulator.on(new Completed(brokenFeature, 1,
                new Result(Status.FAILED, new AssertionError("parse error"), Duration.ofMillis(1)), t2));
        accumulator.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(50)), t2));

        accumulator.close();

        assertThat(out.toString().lines().toList()).containsSubsequence(
                "PickleFlow Run: Nightly [FAILED] (50 ms)",
                "  Feature: Payments [PENDING]",
                "    Scenario: Retryable charge [PASSED] (12 ms)",
                "    Scenario: Pending charge [PENDING] (2 ms)",
                "  Feature: broken.feature [FAILED]",
                "Summary: 3 scenario(s) — 1 passed, 1 failed, 1 pending, 0 skipped",
                "Failures / Pending:",
                "  - Pending charge [PENDING]: not ready",
                "  - broken.feature [FAILED]: parse error");
    }

    @Test
    void writesNothingForAnEmptyRunAndAFeaturesOwnFailureOnce() throws IOException {
        StringBuilder nothing = new StringBuilder();
        Sessions.console(nothing).close();
        assertThat(nothing).isEmpty();

        StringBuilder out = new StringBuilder();
        Sessions.Report acc = Sessions.console(out);

        Leaf skipped = scenario("s1", "Skipped scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Failing hook feature"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skipped));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant later = Instant.parse("2026-01-01T10:00:05Z");
        Instant earlier = Instant.parse("2026-01-01T10:00:01Z");
        acc.on(new Started(feature, 1, later));
        acc.on(new Started(run, 1, earlier));
        acc.on(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature-hook-failed"), Duration.ofMillis(3)), later));
        acc.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(4)), later));

        acc.close();

        assertThat(out.toString().lines().toList()).containsSubsequence(
                "PickleFlow Run: PickleFlow [FAILED] (4 ms)",
                "  Feature: Failing hook feature [FAILED]",
                "    Scenario: Skipped scenario [SKIPPED] (0 ms)",
                "Summary: 1 scenario(s) — 0 passed, 0 failed, 0 pending, 1 skipped",
                "  - Failing hook feature [FAILED]: feature-hook-failed");
        assertThat(out.toString()).containsOnlyOnce("feature-hook-failed");
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> { });
    }

    @Test
    void namesEveryNodeAsWritten() throws IOException {
        StringBuilder out = new StringBuilder();
        Sessions.Report accumulator = Sessions.console(out);
        Leaf scenario = scenario("s1", "Raw scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Raw feature"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "Raw run"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));
        Instant now = Instant.parse("2026-01-01T10:00:00Z");
        accumulator.on(new Completed(scenario, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(2)), now));
        accumulator.on(new Completed(feature, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(3)), now));
        accumulator.on(new Completed(run, 1,
                new Result(Status.PASSED, null, Duration.ofMillis(4)), now));

        accumulator.close();

        assertThat(out.toString()).contains("PickleFlow Run: Raw run [PASSED]", "Feature: Raw feature [PASSED]",
                "Scenario: Raw scenario [PASSED]").doesNotContain("Failures / Pending:");
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }

    @Test
    void listsRuleFailuresAndFeatureFailuresAlongsidePendingScenarios() throws IOException {
        StringBuilder out = new StringBuilder();
        Sessions.Report acc = Sessions.console(out);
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
        acc.on(new Started(run, 1, now));
        acc.on(new Completed(pendingScenario, 1,
                new Result(Status.PENDING, new PendingException("todo"), Duration.ofMillis(1)), now));
        acc.on(new Completed(skippedScenario, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));
        acc.on(new Completed(rule, 1,
                new Result(Status.FAILED, new AssertionError("rule-boom"), Duration.ofMillis(2)), now));
        acc.on(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature-boom"), Duration.ofMillis(3)), now));
        acc.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(5)), now));

        acc.close();

        assertThat(out.toString().lines().toList()).containsSubsequence(
                "PickleFlow Run: Run [FAILED] (5 ms)",
                "  Feature: Feature with pending and failures [FAILED]",
                "  - Pending [PENDING]: todo",
                "  - Broken rule [FAILED]: rule-boom",
                "  - Feature with pending and failures [FAILED]: feature-boom");
    }
}
