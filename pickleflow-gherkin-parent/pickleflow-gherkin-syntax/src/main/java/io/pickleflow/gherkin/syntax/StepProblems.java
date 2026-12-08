package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The arguments of the step problems a run tells of too, so that a run, a build and an editor word them alike through
 * {@link Problem#message(Map)}.
 *
 * @since 0.1.0
 */
public final class StepProblems {

    private StepProblems() {}

    /**
     * The arguments of {@link Problem#STEP_KEYWORD_MISMATCH}.
     *
     * @param text     the step's text
     * @param stepType the definition the step runs with, for another keyword
     * @param keyword  the step's keyword: {@code GIVEN}, {@code WHEN} or {@code THEN}
     * @return the problem's arguments
     */
    public static Map<String, String> keywordMismatch(String text, StepType stepType, StepKeyword keyword) {
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("text", Objects.requireNonNull(text, "text"));
        arguments.put("pattern", stepType.pattern());
        arguments.put("kind", stepType.kind().name().toLowerCase(Locale.ROOT));
        arguments.put("keyword", keyword.name().toLowerCase(Locale.ROOT));
        return arguments;
    }

    /**
     * The arguments of {@link Problem#STEP_ARGUMENT_INVALID}, with the parameter type's
     * {@linkplain ParameterTypeSchema#example() example}, or else a sample read from its regular expressions.
     *
     * @param text     the step's text
     * @param stepType the definition the step nearly matches
     * @param rejected the value its parameter type rejects
     * @return the problem's arguments
     */
    public static Map<String, String> invalidValue(String text, StepType stepType, StepMatcher.Rejected rejected) {
        ParameterTypeSchema parameterType = rejected.parameterType();
        String sample = StepTemplates.sample(parameterType);
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("text", Objects.requireNonNull(text, "text"));
        arguments.put("pattern", stepType.pattern());
        arguments.put("value", rejected.value());
        arguments.put("parameterType", parameterType.placeholder());
        arguments.put("regexps", String.join("\n", parameterType.regexps()));
        arguments.put("sample", sample != null ? sample : "");
        arguments.put("description", parameterType.description());
        return arguments;
    }
}
