package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Microbenchmark of what the engine adds to each scenario: running features of scenarios that do almost nothing, one
 * at a time and side by side, free and under the locks and permits that tags give, with every event heard. Prints
 * the median per scenario of each; asserts only what the timings stand on: every scenario passed, and no constraint
 * let more run at once than it allows.
 */
class EngineSchedulingBenchmarkTest {

    private static final AtomicLong SINK = new AtomicLong();

    /**
     * How scenarios are constrained: by nothing, a shared read lock, one of four write locks, or a pool of two.
     *
     * @param atOnce the most that may run at once under them
     */
    private record Constraints(String name, IntFunction<List<Constraint>> of, int atOnce) {}

    private static final List<Constraints> CONSTRAINTS = List.of(
            new Constraints("none", i -> List.of(), Integer.MAX_VALUE),
            new Constraints("read_lock", i -> List.of(new Lock("db", Lock.Access.READ)), Integer.MAX_VALUE),
            new Constraints("write_locks", i -> List.of(new Lock("table-" + (i % 4), Lock.Access.WRITE)), 4),
            new Constraints("pool_of_two", i -> List.of(new Permit("browsers", 2)), 2));

    @Test
    void runsScenariosOneAtATimeAndSideBySideUnderConstraintsAcrossScales() {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        AtomicLong heard = new AtomicLong();

        System.out.printf(Locale.ROOT, "%n%-10s %-12s %-6s %12s %10s%n",
                "scenarios", "constraints", "par", "us/scenario", "events");
        for (int scenarios : new int[] {200, 2_000}) {
            for (Constraints constraints : CONSTRAINTS) {
                for (int parallelism : new int[] {1, 8}) {
                    DefaultEngine engine = new DefaultEngine(parallelism, Clock.systemUTC());
                    Container feature = feature(scenarios, parallelism, constraints, running, most);

                    most.set(0);
                    heard.set(0);
                    assertThat(engine.run(feature, TestLifetime.root(), event -> heard.incrementAndGet()).status())
                            .isEqualTo(Status.PASSED);
                    assertThat(most.get()).as("%s at %d", constraints.name(), parallelism)
                            .isLessThanOrEqualTo(Math.min(parallelism, constraints.atOnce));
                    long eventsPerRun = heard.get();

                    int batch = Math.max(2, 4_000 / scenarios);
                    double runMs = medianMs(batch, () -> engine.run(feature, TestLifetime.root(),
                            event -> heard.incrementAndGet()).duration().toNanos());
                    assertThat(most.get()).as("%s at %d, measured", constraints.name(), parallelism)
                            .isLessThanOrEqualTo(Math.min(parallelism, constraints.atOnce));
                    System.out.printf(Locale.ROOT, "%-10d %-12s %-6d %12.2f %10d%n", scenarios,
                            constraints.name(), parallelism, runMs * 1_000 / scenarios,
                            eventsPerRun);
                }
            }
        }
        assertThat(SINK.get()).isPositive();
    }

    /** A feature of {@code scenarios} scenarios, each doing a little arithmetic while counting how many run at once. */
    private static Container feature(int scenarios, int parallelism, Constraints constraints, AtomicInteger running,
                                     AtomicInteger most) {
        List<Node> children = new ArrayList<>(scenarios);
        for (int i = 0; i < scenarios; i++) {
            int seed = i;
            children.add(new Leaf(descriptor("scenario-" + i, Descriptor.Kind.SCENARIO), List.of(), List.of(),
                    constraints.of.apply(i), lifetime -> {
                        most.accumulateAndGet(running.incrementAndGet(), Math::max);
                        long x = seed;
                        for (int k = 0; k < 64; k++) {
                            x = x * 6364136223846793005L + 1442695040888963407L;
                        }
                        SINK.addAndGet(x & 1);
                        running.decrementAndGet();
                    }));
        }
        return new Container(descriptor("feature", Descriptor.Kind.FEATURE), parallelism, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), children);
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind) {
        return new Descriptor(id, kind, id, null, null, Location.UNKNOWN, List.of());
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
