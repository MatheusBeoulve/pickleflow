package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.ConfigurerDefinition;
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
 * Microbenchmark of scenarios without steps running nothing: building and running a feature of such scenarios under a
 * scenario around and a configurer, which wrap none of them, beside the same feature whose scenarios hold one step,
 * which they wrap. Prints the median of each over the scales; asserts only what the timings stand on.
 */
class EmptyScenarioBenchmarkTest {

    private static final URI SPEC_URI = URI.create("classpath:bench/empty.feature");
    private static final GherkinParser PARSER = new GherkinParser();
    private static final AtomicLong SINK = new AtomicLong();

    private final AtomicLong arounds = new AtomicLong();
    private final AtomicLong configured = new AtomicLong();

    @Test
    void scenariosWithoutStepsBuildAndRunWithNothingWrappingThemAcrossScales() {
        StepType step = new StepType("bench.step", StepType.Kind.GIVEN, "a step", StepType.PatternKind.EXPRESSION,
                List.of(), StepType.Argument.NONE, "", "");
        TreeBuilder builder = new TreeBuilder(
                List.of(new StepDefinition(step, GlueFilter.NONE, null, null, (lifetime, args, block) -> { },
                        List.of())),
                List.of(),
                List.of(new AroundDefinition("Bench.around", "scenario", 0, GlueFilter.NONE, null, execution -> {
                    arounds.incrementAndGet();
                    execution.proceed();
                }, List.of())),
                List.of(), List.of(new ConfigurerDefinition(0, GlueFilter.NONE, () -> scope ->
                        configured.incrementAndGet())));
        DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());

        System.out.printf(Locale.ROOT, "%n%-10s %-8s %10s %10s%n", "scenarios", "steps", "build_ms", "run_ms");
        for (int scenarios : new int[] {100, 1_000, 5_000}) {
            for (boolean withSteps : new boolean[] {false, true}) {
                List<Feature> features = PARSER.read(feature(scenarios, withSteps), SPEC_URI);
                Container built = builder.build("empty.feature", SPEC_URI, features, true).features().get(0);
                arounds.set(0);
                configured.set(0);
                assertThat(engine.run(built, TestLifetime.root(), event -> { }).status()).isEqualTo(Status.PASSED);
                assertThat(arounds.get()).as("the around wraps only scenarios with steps")
                        .isEqualTo(withSteps ? scenarios : 0);
                assertThat(configured.get()).as("the configurer configures only scenarios with steps")
                        .isEqualTo(withSteps ? scenarios : 0);

                int batch = Math.max(3, 5_000 / scenarios);
                double buildMs = medianMs(batch, () -> builder.build("empty.feature", SPEC_URI, features, true)
                        .features().get(0).children().size());
                // a built tree is immutable: it runs again as built, its configurers made once
                double runMs = medianMs(batch, () -> engine.run(built, TestLifetime.root(), event -> { })
                        .duration().toNanos());
                System.out.printf(Locale.ROOT, "%-10d %-8s %10.3f %10.3f%n", scenarios, withSteps ? "one" : "none",
                        buildMs, runMs);
            }
        }
        assertThat(SINK.get()).isPositive();
    }

    private static String feature(int scenarios, boolean withSteps) {
        StringBuilder text = new StringBuilder(scenarios * 40);
        text.append("Feature: Empty\n");
        for (int i = 0; i < scenarios; i++) {
            text.append("  Scenario: Scenario ").append(i).append('\n');
            if (withSteps) {
                text.append("    Given a step\n");
            }
        }
        return text.toString();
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
