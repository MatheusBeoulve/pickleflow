package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.AT;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.container;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.failure;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.outcome;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.passed;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.step;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Microbenchmark of the reports a run writes: each listener told every event of runs of growing size, scenarios of
 * three steps, one in ten failing, each logging a line, as a run tells them. Prints the median per scenario and the
 * size written; asserts only what the timings stand on: each report wrote something, and as much at every repeat.
 */
class ReportsBenchmarkTest {

    private static final AtomicLong SINK = new AtomicLong();

    private record Report(String name, Function<StringBuilder, RunListener> make) {}

    private static final List<Report> REPORTS = List.of(
            new Report("console", ConsoleListener::new),
            new Report("junit-xml", JUnitXmlListener::new),
            new Report("results", out -> new ResultsListener(out, null)),
            new Report("events", out -> new EventsListener(out, null)),
            new Report("cucumber-json", out -> new CucumberJsonListener(out, null)),
            new Report("teamcity", out -> new TeamCityListener(out, TeamCityListener.Detail.STEPS)));

    @Test
    void writesEveryReportOfRunsAcrossScales() {
        System.out.printf(Locale.ROOT, "%n%-10s %-14s %12s %12s%n", "scenarios", "report", "us/scenario", "bytes");
        for (int scenarios : new int[] {100, 1_000, 10_000}) {
            List<RunEvent> events = events(scenarios);
            for (Report report : REPORTS) {
                long size = write(report, events);
                assertThat(size).as(report.name()).isPositive();

                int batch = Math.max(1, 2_000 / scenarios);
                double ms = medianMs(batch, () -> {
                    long written = write(report, events);
                    assertThat(written).as("%s writes the same at every repeat", report.name()).isEqualTo(size);
                    return written;
                });
                System.out.printf(Locale.ROOT, "%-10d %-14s %12.2f %12d%n", scenarios, report.name(),
                        ms * 1_000 / scenarios, size);
            }
        }
        assertThat(SINK.get()).isPositive();
    }

    private static long write(Report report, List<RunEvent> events) {
        StringBuilder out = new StringBuilder();
        try (RunListener listener = report.make().apply(out)) {
            for (RunEvent event : events) {
                listener.on(event);
            }
        }
        return out.length();
    }

    /** The events of a run of {@code scenarios} scenarios, in features of 50, in the order a run tells them. */
    private static List<RunEvent> events(int scenarios) {
        List<PlanNode> features = new ArrayList<>();
        for (int f = 0; f * 50 < scenarios; f++) {
            String path = "features/area" + f + ".feature";
            List<PlanNode> children = new ArrayList<>();
            for (int s = 0; s < Math.min(50, scenarios - f * 50); s++) {
                int line = 3 + s * 5;
                String id = path + ":" + line;
                children.add(container(Kind.SCENARIO, id, "Scenario " + s, line, List.of(
                        step(path + ":" + (line + 1), "Given a customer with 3 items", line + 1),
                        step(path + ":" + (line + 2), "When they pay with \"card\"", line + 2),
                        step(path + ":" + (line + 3), "Then the order is confirmed", line + 3))));
            }
            features.add(container(Kind.FEATURE, path + ":1", "Area " + f, 1, children));
        }
        PlanNode root = run(features);

        List<RunEvent> events = new ArrayList<>();
        events.add(new Plan("pickleflow", root, AT));
        events.add(new NodeStarted(root.id(), AT));
        int index = 0;
        for (PlanNode feature : root.children()) {
            events.add(new NodeStarted(feature.id(), AT));
            for (PlanNode scenario : feature.children()) {
                boolean fails = index++ % 10 == 9;
                events.add(new NodeStarted(scenario.id(), AT));
                for (int k = 0; k < scenario.children().size(); k++) {
                    PlanNode step = scenario.children().get(k);
                    Outcome outcome = fails && k == 2
                            ? outcome(Status.FAILED, failure("expected confirmed but was pending in " + step.id()), 2)
                            : passed(1);
                    events.add(new NodeStarted(step.id(), AT));
                    events.add(new NodeFinished(step.id(), outcome, AT));
                    events.add(new NodeCompleted(step.id(), outcome, AT));
                }
                events.add(new Published(scenario.id(), Published.LOG, Map.of(),
                        new Content("text/plain", new Content.Text("order " + index + " placed")), AT));
                Outcome result = fails ? outcome(Status.FAILED, failure("scenario " + scenario.id() + " failed"), 5)
                        : passed(3);
                events.add(new NodeFinished(scenario.id(), result, AT));
                events.add(new NodeCompleted(scenario.id(), result, AT));
            }
            events.add(new NodeFinished(feature.id(), outcome(Status.FAILED, null, 150), AT));
            events.add(new NodeCompleted(feature.id(), outcome(Status.FAILED, null, 150), AT));
        }
        events.add(new NodeFinished(root.id(), outcome(Status.FAILED, null, 1_000), AT));
        events.add(new NodeCompleted(root.id(), outcome(Status.FAILED, null, 1_000), AT));
        return events;
    }

    /** The median of 7 samples, each the mean of {@code batch} runs, after as many runs again to warm up. */
    private static double medianMs(int batch, LongSupplier work) {
        long acc = 0;
        for (int i = 0; i < batch * 7; i++) {
            acc += work.getAsLong();
        }
        double[] samples = new double[7];
        for (int s = 0; s < samples.length; s++) {
            long start = System.nanoTime();
            for (int i = 0; i < batch; i++) {
                acc += work.getAsLong();
            }
            samples[s] = (System.nanoTime() - start) / 1e6 / batch;
        }
        SINK.addAndGet(acc);
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }
}
