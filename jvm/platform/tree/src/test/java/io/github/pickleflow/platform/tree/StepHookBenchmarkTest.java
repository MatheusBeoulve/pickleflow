package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Microbenchmark of step-scoped arounds resolved once per scenario: building and running features with 0 vs 2 step
 * hooks across scales. Prints the median of each; asserts only what the timings stand on.
 */
class StepHookBenchmarkTest {

    private static final URI SPEC_URI = URI.create("classpath:bench/step-hooks.feature");
    private static final GherkinParser PARSER = new GherkinParser();
    private static final AtomicLong SINK = new AtomicLong();
    private static final int STEPS_PER_SCENARIO = 10;

    private final AtomicLong hookCalls = new AtomicLong();

    @Test
    void stepHooksResolveOncePerScenarioAndRunAcrossScales() {
        StepType step = new StepType("bench.step", StepType.Kind.GIVEN, "a step", StepType.PatternKind.EXPRESSION,
                List.of(), StepType.Argument.NONE, "", "");
        DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());

        System.out.printf(Locale.ROOT, "%n%-10s %-8s %10s %10s%n", "scenarios", "hooks", "build_ms", "run_ms");
        for (int scenarios : new int[] {100, 1_000, 5_000}) {
            List<Feature> features = PARSER.read(feature(scenarios), SPEC_URI);
            for (int hooks : new int[] {0, 2}) {
                List<AroundDefinition> arounds = hooks == 0 ? List.of() : List.of(
                        new AroundDefinition("Bench.beforeStep", "step", 0, GlueFilter.NONE, null, execution -> {
                            hookCalls.incrementAndGet();
                            execution.proceed();
                        }, List.of(), Around.Phase.BEFORE, "Bench.beforeStep()"),
                        new AroundDefinition("Bench.afterStep", "step", 0, GlueFilter.NONE, null, execution -> {
                            execution.proceed();
                            hookCalls.incrementAndGet();
                        }, List.of(), Around.Phase.AFTER, "Bench.afterStep()"));
                TreeBuilder builder = new TreeBuilder(
                        List.of(new StepDefinition(step, GlueFilter.NONE, null, null,
                                (lifetime, args, block) -> { }, List.of())),
                        List.of(), arounds, List.of());
                Container built = builder.build("step-hooks.feature", SPEC_URI, features, true).features().get(0);
                hookCalls.set(0);
                assertThat(engine.run(built, TestLifetime.root(), event -> { }).status()).isEqualTo(Status.PASSED);
                assertThat(hookCalls.get()).isEqualTo((long) scenarios * STEPS_PER_SCENARIO * hooks);

                int batch = Math.max(3, 2_000 / scenarios);
                double buildMs = medianMs(batch, () -> builder.build("step-hooks.feature", SPEC_URI, features, true)
                        .features().get(0).children().size());
                double runMs = medianMs(batch, () -> engine.run(built, TestLifetime.root(), event -> { })
                        .duration().toNanos());
                System.out.printf(Locale.ROOT, "%-10d %-8d %10.3f %10.3f%n", scenarios, hooks, buildMs, runMs);
            }
        }
        assertThat(SINK.get()).isPositive();
    }

    private static String feature(int scenarios) {
        StringBuilder text = new StringBuilder(scenarios * 180);
        text.append("Feature: Step hooks\n");
        for (int i = 0; i < scenarios; i++) {
            text.append("  Scenario: Scenario ").append(i).append('\n');
            for (int s = 0; s < STEPS_PER_SCENARIO; s++) {
                text.append("    Given a step\n");
            }
        }
        return text.toString();
    }

    private static double medianMs(int batch, LongSupplier work) {
        long acc = 0;
        for (int i = 0; i < batch * 5; i++) {
            acc += work.getAsLong();
        }
        double[] samples = new double[5];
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
