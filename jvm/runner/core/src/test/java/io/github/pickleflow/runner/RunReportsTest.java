package io.github.pickleflow.runner;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.reporting.api.RunListener;
import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunReportsTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final Result PASSED = new Result(Status.PASSED, null, Duration.ofMillis(1));

    @Test
    void tellsEachReportOfEveryEventOneAtATimeInTheSameOrderWhateverThreadTheyComeFrom() throws Exception {
        int features = 8;
        int scenarios = 25;
        List<Container> featureNodes = new ArrayList<>();
        for (int f = 0; f < features; f++) {
            List<Node> children = new ArrayList<>();
            for (int s = 0; s < scenarios; s++) {
                children.add(scenario("f" + f + ".feature:" + (s + 2)));
            }
            featureNodes.add(new Container(descriptor("f" + f + ".feature:1", Descriptor.Kind.FEATURE), 0,
                    OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), children));
        }
        Container run = new Container(descriptor("run", Descriptor.Kind.RUN), features, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.copyOf(featureNodes));
        Recording first = new Recording();
        Recording second = new Recording();
        RunReports reports = new RunReports(List.of(new RunReports.Report("first", first, null),
                new RunReports.Report("second", second, null)),
                InterchangeEvents.DEFAULT_MAX_CONTENT_BYTES);

        reports.on(new Started(run, NOW));
        ExecutorService pool = Executors.newFixedThreadPool(features);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (Container feature : featureNodes) {
                running.add(pool.submit(() -> {
                    start.await();
                    reports.on(new Started(feature, NOW));
                    for (Node scenario : feature.children()) {
                        reports.on(new Started(scenario, NOW));
                        reports.on(new Completed(scenario, PASSED, NOW));
                    }
                    reports.on(new Completed(feature, PASSED, NOW));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> feature : running) {
                feature.get();
            }
        } finally {
            pool.shutdownNow();
        }
        reports.on(new Completed(run, PASSED, NOW));
        reports.close();

        assertThat(first.overlapped).as("never told of two events at once").isFalse();
        assertThat(second.overlapped).isFalse();
        assertThat(first.told).hasSize(2 + features * (2 + 2 * scenarios) + 1).isEqualTo(second.told);
        assertThat(first.told.getFirst()).isInstanceOf(Plan.class);
        assertThat(first.told.getLast()).isInstanceOf(NodeCompleted.class)
                .extracting(event -> ((NodeCompleted) event).node()).isEqualTo("run");
        for (int f = 0; f < features; f++) {
            String feature = "f" + f + ".feature:";
            assertThat(first.told.stream().filter(NodeStarted.class::isInstance).map(NodeStarted.class::cast)
                    .map(NodeStarted::node).filter(node -> node.startsWith(feature)).toList())
                    .as("a feature's events in the order they happened")
                    .isEqualTo(IntStream.rangeClosed(1, scenarios + 1).mapToObj(line -> feature + line).toList());
        }
        assertThat(first.closed).isEqualTo(1);
    }

    @Test
    void tellsAReportThatFailedNothingMoreAndTheOthersGoOn() throws IOException {
        Recording failing = new Recording() {
            @Override
            public void on(RunEvent event) {
                super.on(event);
                if (event instanceof NodeStarted) {
                    throw new IllegalStateException("cannot write");
                }
            }
        };
        Recording other = new Recording();
        Output failingOutput = new Output();
        RunReports reports = new RunReports(List.of(new RunReports.Report("failing", failing, failingOutput),
                new RunReports.Report("other", other, null)),
                InterchangeEvents.DEFAULT_MAX_CONTENT_BYTES);
        Container run = new Container(descriptor("run", Descriptor.Kind.RUN), 0, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of());

        reports.on(new Started(run, NOW));
        reports.on(new Completed(run, PASSED, NOW));
        reports.close();
        reports.close();
        reports.on(new Completed(run, PASSED, NOW));

        assertThat(failing.told).as("the plan, then the event it failed on").hasSize(2);
        assertThat(failing.closed).as("not finished").isZero();
        assertThat(failingOutput.closed).as("but its output let go of").isEqualTo(1);
        assertThat(other.told).hasSize(3);
        assertThat(other.closed).isEqualTo(1);
    }

    @Test
    void closesEachReportThenItsOutputAndThrowsWhatFailedTheRestSuppressed() {
        List<String> finished = new CopyOnWriteArrayList<>();
        Recording breaks = new Recording() {
            @Override
            public void close() {
                finished.add("breaks");
                throw new UncheckedIOException(new IOException("disk full"));
            }
        };
        Closeable output = () -> {
            finished.add("breaks' output");
            throw new IOException("cannot move");
        };
        Recording fine = new Recording() {
            @Override
            public void close() {
                finished.add("fine");
            }
        };
        RunReports reports = new RunReports(List.of(new RunReports.Report("breaks", breaks, output),
                new RunReports.Report("fine", fine, () -> finished.add("fine's output"))),
                InterchangeEvents.DEFAULT_MAX_CONTENT_BYTES);

        assertThatThrownBy(reports::close).isInstanceOf(UncheckedIOException.class).hasMessageContaining("disk full")
                .satisfies(thrown -> assertThat(thrown.getSuppressed()).singleElement()
                        .satisfies(suppressed -> assertThat(suppressed).hasMessage("cannot finish the breaks report")
                                .hasRootCauseMessage("cannot move")));
        assertThat(finished).containsExactly("breaks", "breaks' output", "fine", "fine's output");
    }

    private static Leaf scenario(String id) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO), List.of(), List.of(), List.of(), lifetime -> { });
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind) {
        return new Descriptor(id, kind, id, null, null, Location.UNKNOWN, List.of());
    }

    /** A report recording what it is told, and whether it was ever told of two events at once. */
    private static class Recording implements RunListener {

        final List<RunEvent> told = new ArrayList<>();
        final AtomicInteger telling = new AtomicInteger();
        volatile boolean overlapped;
        int closed;

        @Override
        public void on(RunEvent event) {
            if (telling.incrementAndGet() > 1) {
                overlapped = true;
            }
            told.add(event);
            Thread.onSpinWait();
            telling.decrementAndGet();
        }

        @Override
        public void close() {
            closed++;
        }
    }

    /** An output counting how often it is closed. */
    private static final class Output implements Closeable {

        int closed;

        @Override
        public void close() {
            closed++;
        }
    }
}
