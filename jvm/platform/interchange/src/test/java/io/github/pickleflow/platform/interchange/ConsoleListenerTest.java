package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleListenerTest {

    @Test
    void printsRunSummaryAndFailuresOnSessionClose() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream reporter = new PrintStream(bytes, true, StandardCharsets.UTF_8);

        Leaf passing = scenario("s1", "Successful checkout");
        Leaf failing = scenario("s2", "Declined card");
        Leaf pending = scenario("s3", "Apple Pay");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Payments"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(passing, failing, pending));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.console(reporter)) {
            session.on(new Completed(passing, 1, new Result(Status.PASSED, null, Duration.ofMillis(12)), now));
            session.on(new Completed(failing, 1,
                    new Result(Status.FAILED, new AssertionError("expected 200 but was 500"),
                            Duration.ofMillis(8)), now));
            session.on(new Completed(pending, 1,
                    new Result(Status.PENDING, new PendingException("TODO"), Duration.ofMillis(2)), now));
            session.on(new Completed(feature, 1,
                    new Result(Status.FAILED, new AssertionError("feature failed"), Duration.ofMillis(22)), now));
            session.on(new Completed(run, 1,
                    new Result(Status.FAILED, new AssertionError("run failed"), Duration.ofMillis(25)), now));
        }

        String output = bytes.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("PickleFlow Run: PickleFlow [FAILED]")
                .contains("Feature: Payments [FAILED]")
                .contains("Scenario: Successful checkout [PASSED]")
                .contains("Scenario: Declined card [FAILED]")
                .contains("Scenario: Apple Pay [PENDING]")
                .contains("Summary: 3 scenario(s) — 1 passed, 1 failed, 1 pending, 0 skipped")
                .contains("expected 200 but was 500");
    }

    @Test
    void derivesEffectiveFeatureAndRunFailureStatusWhenContainersContinueOnChildFailure() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream reporter = new PrintStream(bytes, true, StandardCharsets.UTF_8);

        Leaf failing = scenario("s1", "Broken payment");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Payments"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(failing));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.console(reporter)) {
            session.on(new Completed(failing, 1,
                    new Result(Status.FAILED, new AssertionError("boom"), Duration.ofMillis(5)), now));
            session.on(new Completed(feature, 1, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
            session.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(7)), now));
        }

        String output = bytes.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("PickleFlow Run: PickleFlow [FAILED]")
                .contains("Feature: Payments [FAILED]")
                .contains("Summary: 1 scenario(s) — 0 passed, 1 failed, 0 pending, 0 skipped");
    }

    @Test
    void printsSkippedScenariosAndIgnoresEmptyRuns() throws Exception {
        ByteArrayOutputStream emptyBytes = new ByteArrayOutputStream();
        PrintStream emptyReporter = new PrintStream(emptyBytes, true, StandardCharsets.UTF_8);
        Sessions.console(emptyReporter).close();
        assertThat(emptyBytes.toString(StandardCharsets.UTF_8)).isEmpty();

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream reporter = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        Leaf skipped = scenario("s-skip", "Skipped checkout");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Orders"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skipped));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));
        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.console(reporter)) {
            session.on(new Completed(skipped, 0, new Result(Status.SKIPPED, null, Duration.ZERO), now));
            session.on(new Completed(feature, 1, new Result(Status.PASSED, null, Duration.ofMillis(1)), now));
            session.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(2)), now));
        }
        assertThat(bytes.toString(StandardCharsets.UTF_8))
                .contains("Scenario: Skipped checkout [SKIPPED]")
                .contains("0 passed, 0 failed, 0 pending, 1 skipped");
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> { });
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }
}
