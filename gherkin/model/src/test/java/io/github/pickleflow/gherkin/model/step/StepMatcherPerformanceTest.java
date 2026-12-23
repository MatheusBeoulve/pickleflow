package io.github.pickleflow.gherkin.model.step;

import io.github.pickleflow.gherkin.model.StepKeyword;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards {@link StepMatcher} compile and lookup performance with generous build-time thresholds (using warmup and
 * median over multiple batches to resist GC jitter).
 */
class StepMatcherPerformanceTest {

    @Test
    void compilingOneThousandStepsWithFourHundredParameterTypesStaysFast() {
        List<ParameterTypeSchema> parameterTypes = parameterTypes(400);
        List<StepType> steps = steps(1_000, 400);

        // Warmup
        for (int i = 0; i < 3; i++) {
            StepMatcher.of(steps, parameterTypes);
        }

        double compileMs = medianMs(5, () -> StepMatcher.of(steps, parameterTypes).isEmpty() ? 0L : steps.size());

        // Regression guard: before first-char indexing and pattern caching this exceeded 300-600 ms.
        assertThat(compileMs)
                .as("compile 1,000 steps with 400 parameter types (ms)")
                .isLessThan(200.0);
    }

    @Test
    void reusingNotationForCapturesAvoidsReindexingAndRegexCompilation() {
        List<ParameterTypeSchema> parameterTypes = parameterTypes(400);
        List<StepType> steps = steps(500, 400);

        StepMatcher.Notation notation = StepMatcher.notation(parameterTypes);
        for (int i = 0; i < 3; i++) {
            int count = 0;
            for (StepType step : steps) {
                count += notation.captures(step).size();
            }
            assertThat(count).isEqualTo(1_000);
        }

        double capturesMs = medianMs(5, () -> {
            StepMatcher.Notation reused = StepMatcher.notation(parameterTypes);
            long total = 0;
            for (StepType step : steps) {
                total += reused.captures(step).size();
            }
            return total;
        });

        assertThat(capturesMs)
                .as("extract captures for 500 steps with 400 parameter types via reused Notation (ms)")
                .isLessThan(150.0);
    }

    @Test
    void matchingAcrossOneThousandStepsStaysFast() {
        List<ParameterTypeSchema> parameterTypes = parameterTypes(100);
        List<StepType> steps = steps(1_000, 100);
        StepMatcher matcher = StepMatcher.of(steps, parameterTypes);
        List<String> texts = new ArrayList<>(200);
        for (int i = 0; i < 200; i++) {
            int s = i * 5;
            texts.add(s % 2 == 0
                    ? "step " + s + " has foo_123 and 42"
                    : "step " + s + " runs with \"hello\" and 7");
        }

        for (int i = 0; i < 5; i++) {
            for (int t = 0; t < texts.size(); t++) {
                StepKeyword keyword = (t * 5) % 2 == 0 ? StepKeyword.GIVEN : StepKeyword.WHEN;
                assertThat(matcher.match(keyword, texts.get(t), 0)).hasSize(1);
            }
        }

        double matchMs = medianMs(10, () -> {
            long matched = 0;
            for (int t = 0; t < texts.size(); t++) {
                StepKeyword keyword = (t * 5) % 2 == 0 ? StepKeyword.GIVEN : StepKeyword.WHEN;
                matched += matcher.match(keyword, texts.get(t), 0).size();
            }
            return matched;
        });

        assertThat(matchMs)
                .as("match 200 steps against 1,000 definitions (ms)")
                .isLessThan(50.0);
    }

    private static List<ParameterTypeSchema> parameterTypes(int count) {
        List<ParameterTypeSchema> types = new ArrayList<>(ParameterTypeSchema.defaults());
        for (int i = 0; i < count; i++) {
            types.add(new ParameterTypeSchema("{pt_" + i + "}", List.of("[a-z0-9_-]+"), 0, "", "String", "", ""));
        }
        return List.copyOf(types);
    }

    private static List<StepType> steps(int stepCount, int paramCount) {
        List<StepType> steps = new ArrayList<>(stepCount);
        for (int i = 0; i < stepCount; i++) {
            if (i % 2 == 0) {
                steps.add(new StepType("s" + i, StepType.Kind.GIVEN,
                        "step " + i + " has {pt_" + (i % paramCount) + "} and {int}",
                        StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", ""));
            } else {
                steps.add(new StepType("s" + i, StepType.Kind.WHEN,
                        "step " + i + " runs with {string} and {int}",
                        StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", ""));
            }
        }
        return List.copyOf(steps);
    }

    private static double medianMs(int runs, LongSupplier operation) {
        long[] nanos = new long[runs];
        for (int i = 0; i < runs; i++) {
            long start = System.nanoTime();
            long result = operation.getAsLong();
            nanos[i] = System.nanoTime() - start;
            assertThat(result).isGreaterThan(0);
        }
        Arrays.sort(nanos);
        return nanos[runs / 2] / 1_000_000.0;
    }
}
