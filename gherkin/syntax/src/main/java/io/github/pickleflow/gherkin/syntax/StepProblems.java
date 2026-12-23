package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;

import java.util.LinkedHashMap;
import java.util.List;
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
     * A problem's arguments: those that are texts and those that are lists.
     *
     * @param texts the text arguments
     * @param lists the list arguments
     */
    public record Arguments(Map<String, String> texts, Map<String, List<String>> lists) {

        /**
         * Copies the arguments.
         */
        public Arguments {
            texts = Map.copyOf(texts);
            lists = Map.copyOf(lists);
        }

        /**
         * @param problem the problem they describe
         * @return it in English
         */
        public String message(Problem problem) {
            return problem.message(texts, lists);
        }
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
    public static Arguments invalidValue(String text, StepType stepType, StepMatcher.Rejected rejected) {
        ParameterTypeSchema parameterType = rejected.parameterType();
        String sample = StepTemplates.sample(parameterType);
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("text", Objects.requireNonNull(text, "text"));
        arguments.put("pattern", stepType.pattern());
        arguments.put("value", rejected.value());
        arguments.put("parameterType", parameterType.placeholder());
        arguments.put("sample", sample != null ? sample : "");
        arguments.put("description", parameterType.description());
        return new Arguments(arguments, Map.of("regexps", parameterType.regexps()));
    }
}
