package io.github.pickleflow.gherkin;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.parser.GherkinParserTest;
import io.github.pickleflow.gherkin.writer.GherkinWriter;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Microbenchmark of descriptions kept as written: reading features whose feature and scenarios carry indented
 * descriptions, with blank and trailing-space lines, and writing them back, which indents them anew. Prints the
 * median of each over the scales; asserts only what the timings stand on.
 */
class DescriptionBenchmarkTest {

    private static final AtomicLong SINK = new AtomicLong();

    private final GherkinParser parser = new GherkinParser(GherkinParserTest.DIALECTS);
    private final GherkinWriter writer = new GherkinWriter(GherkinParserTest.DIALECTS);

    @Test
    void readsAndWritesDescriptionsAsWrittenAcrossScales() {
        System.out.printf(Locale.ROOT, "%n%-10s %9s %9s %10s %10s%n", "scenarios", "lines", "chars", "read_ms",
                "write_ms");
        for (int scenarios : new int[] {100, 1_000, 5_000}) {
            String text = feature(scenarios);
            Feature feature = parser.read(text, null).get(0);
            assertThat(feature.scenarios()).hasSize(scenarios);
            assertThat(feature.scenarios().get(0).description())
                    .isEqualTo("    Paying with a card  \n      across lines\n  \n    with a blank line");
            String written = writer.write(feature);
            Feature again = parser.read(written, null).get(0);
            assertThat(again.scenarios().get(0).description())
                    .isEqualTo("    Paying with a card\n      across lines\n\n    with a blank line");
            assertThat(writer.write(again)).as("writing back is stable").isEqualTo(written);

            int batch = Math.max(3, 20_000 / scenarios);
            double readMs = medianMs(batch, () -> parser.read(text, null).get(0).scenarios().size());
            double writeMs = medianMs(batch, () -> writer.write(feature).length());
            System.out.printf(Locale.ROOT, "%-10d %9d %9d %10.3f %10.3f%n", scenarios,
                    text.lines().count(), text.length(), readMs, writeMs);
        }
        assertThat(SINK.get()).isPositive();
    }

    /** A feature of {@code scenarios} scenarios, each with a description of indented, blank and trailing-space lines. */
    private static String feature(int scenarios) {
        StringBuilder text = new StringBuilder(scenarios * 160);
        text.append("Feature: Paying\n  As a shopper\n    I pay for what I buy\n\n");
        for (int i = 0; i < scenarios; i++) {
            text.append("  Scenario: Paying ").append(i).append('\n')
                    .append("    Paying with a card  \n      across lines\n  \n    with a blank line\n")
                    .append("    Given a cart of ").append(i).append(" items\n\n");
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
