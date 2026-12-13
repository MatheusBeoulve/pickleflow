package io.pickleflow.reporting.console;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.reporting.api.ReporterFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleReporterTest {

    @Test
    void printsRunSummaryAndFailuresOnRunCompletion() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleReporter reporter = new ConsoleReporter(new PrintStream(bytes, true, StandardCharsets.UTF_8));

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
        reporter.on(new Completed(passing, 1, new Result(Status.PASSED, null, Duration.ofMillis(12)), now));
        reporter.on(new Completed(failing, 1,
                new Result(Status.FAILED, new AssertionError("expected 200 but was 500"), Duration.ofMillis(8)), now));
        reporter.on(new Completed(pending, 1,
                new Result(Status.PENDING, new PendingException("TODO"), Duration.ofMillis(2)), now));
        reporter.on(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature failed"), Duration.ofMillis(22)), now));
        reporter.on(new Completed(run, 1,
                new Result(Status.FAILED, new AssertionError("run failed"), Duration.ofMillis(25)), now));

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
    void factoryHonorsConfigurationFlag() {
        ReporterFactory factory = ServiceLoader.load(ReporterFactory.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.id().equals("console"))
                .findFirst()
                .orElseThrow();

        assertThat(factory.create(config(null))).isPresent();
        assertThat(factory.create(config(false))).isEmpty();
    }

    @Test
    void derivesEffectiveFeatureAndRunFailureStatusWhenContainersContinueOnChildFailure() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleReporter reporter = new ConsoleReporter(new PrintStream(bytes, true, StandardCharsets.UTF_8));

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
        reporter.on(new Completed(failing, 1,
                new Result(Status.FAILED, new AssertionError("boom"), Duration.ofMillis(5)), now));
        reporter.on(new Completed(feature, 1, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
        reporter.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(7)), now));

        String output = bytes.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("PickleFlow Run: PickleFlow [FAILED]")
                .contains("Feature: Payments [FAILED]")
                .contains("Summary: 1 scenario(s) — 0 passed, 1 failed, 0 pending, 0 skipped");
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> {});
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }

    private static Configuration config(@Nullable Boolean enabled) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if (ConsoleReporterFactory.ENABLED_KEY.equals(key) && enabled != null) {
                    return Optional.of(clazz.cast(enabled));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }
}
