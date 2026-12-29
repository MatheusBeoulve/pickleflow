package io.github.pickleflow.gherkin.model.step;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A compiled step definition: {@code outline} also matches outline placeholders, {@code plain} does not. Both are
 * {@code null} when it cannot compile, for {@code problem}. {@code loose} matches its literal text with any value
 * for each parameter, group per parameter, for {@linkplain StepMatcher#nearMisses near misses}; {@code null} for a
 * regular expression, or a step expression with too little literal text to tell a near miss from another step.
 * {@code prefix} and {@code suffix} are the literal text a step expression starts and ends with, which every text
 * its patterns match starts and ends with: checked before them, they rule out most definitions without running a
 * pattern. Both are empty for a regular expression.
 *
 * <p>{@code outline} and {@code loose} are compiled lazily on first use so compilations and runs that never touch
 * outline templates or near misses skip those {@link Pattern#compile(String)} calls.</p>
 */
final class CompiledStep {

    /**
     * Where an argument's groups are in a compiled pattern: the group of its text, and the groups that may hold its
     * value, one per regular expression alternative; none when the whole text is the value. A step expression's also
     * has its parameter type, and the pattern of the texts that type accepts, for
     * {@linkplain StepMatcher#nearMisses near misses}.
     */
    record Capture(String name, String type, String parameterType, String escape, int group,
                   List<Integer> valueGroups, @Nullable ParameterTypeSchema parameter, @Nullable Pattern accepts) {
    }

    private final StepType stepType;
    private final @Nullable Pattern plain;
    private final @Nullable String outlineSource;
    private final @Nullable String looseSource;
    private final List<Capture> captures;
    private final @Nullable String problem;
    private final String prefix;
    private final String suffix;
    private volatile @Nullable Pattern outline;
    private volatile boolean outlineCompiled;
    private volatile @Nullable Pattern loose;
    private volatile boolean looseCompiled;

    CompiledStep(StepType stepType, @Nullable Pattern plain, @Nullable String outlineSource,
                 @Nullable String looseSource, List<Capture> captures, @Nullable String problem,
                 String prefix, String suffix) {
        this.stepType = stepType;
        this.plain = plain;
        this.outlineSource = outlineSource;
        this.looseSource = looseSource;
        this.captures = captures;
        this.problem = problem;
        this.prefix = prefix;
        this.suffix = suffix;
    }

    static CompiledStep regex(StepType stepType, Pattern pattern, List<Capture> captures) {
        CompiledStep step = new CompiledStep(stepType, pattern, null, null, captures, null, "", "");
        step.outline = pattern;
        step.outlineCompiled = true;
        step.looseCompiled = true;
        return step;
    }

    static CompiledStep invalid(StepType stepType, String problem) {
        CompiledStep step = new CompiledStep(stepType, null, null, null, List.of(), problem, "", "");
        step.outlineCompiled = true;
        step.looseCompiled = true;
        return step;
    }

    StepType stepType() {
        return stepType;
    }

    @Nullable Pattern plain() {
        return plain;
    }

    @Nullable Pattern outline() {
        if (!outlineCompiled) {
            outline = compileLazy(outlineSource);
            outlineCompiled = true;
        }
        return outline;
    }

    @Nullable Pattern loose() {
        if (!looseCompiled) {
            loose = compileLazy(looseSource);
            looseCompiled = true;
        }
        return loose;
    }

    List<Capture> captures() {
        return captures;
    }

    @Nullable String problem() {
        return problem;
    }

    String prefix() {
        return prefix;
    }

    /** Whether {@code text} has the literal text this step's patterns start and end with: they cannot match else. */
    boolean mayMatch(String text) {
        return text.length() >= prefix.length() + suffix.length()
                && text.startsWith(prefix) && text.endsWith(suffix);
    }

    private static @Nullable Pattern compileLazy(@Nullable String source) {
        if (source == null) {
            return null;
        }
        try {
            return Pattern.compile(source);
        } catch (PatternSyntaxException e) {
            return null;
        }
    }
}
