package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StepExpressionAnalysisTest {

    @Test
    void highlightsParametersAndCompletesInsideBraces() {
        // the matcher reads "(s)", "/" and "\\" as themselves, so only the known placeholders are parameters
        String pattern = "I have {int} book(s)/item(s) \\{x} {unknown}";
        assertThat(StepExpressionAnalysis.highlights(pattern, StepType.PatternKind.EXPRESSION,
                ParameterTypeSchema.defaults()))
                .extracting(h -> pattern.substring(h.offset(), h.end()))
                .containsExactly("{int}");

        // a vocabulary writing its parameters its own way is highlighted its own way, longest placeholder first
        List<ParameterTypeSchema> dollar = List.of(
                new ParameterTypeSchema("$int", List.of("-?\\d+"), 0, "", "int", ""),
                new ParameterTypeSchema("$integer", List.of("-?\\d+"), 0, "", "int", ""));
        String dollarPattern = "I have $integer or $int {int}";
        assertThat(StepExpressionAnalysis.highlights(dollarPattern, StepType.PatternKind.EXPRESSION, dollar))
                .extracting(h -> dollarPattern.substring(h.offset(), h.end()))
                .containsExactly("$integer", "$int");

        // a regular expression's parameters are its outermost capturing groups
        String regex = "^I (?:really )?pay (\\d+(?:\\.\\d+)?) in (?<currency>[A-Z(]+)(?=!)$";
        assertThat(StepExpressionAnalysis.highlights(regex, StepType.PatternKind.REGEX, List.of()))
                .extracting(h -> regex.substring(h.offset(), h.end()))
                .containsExactly("(\\d+(?:\\.\\d+)?)", "(?<currency>[A-Z(]+)");

        String typing = "I have {in";
        List<StepExpressionAnalysis.Completion> completions = StepExpressionAnalysis.completions(
                typing, typing.length(), ParameterTypeSchema.defaults());
        assertThat(completions).extracting(StepExpressionAnalysis.Completion::label)
                .containsExactly("{int}");
        assertThat(completions.get(0).offset()).isEqualTo(7);
        assertThat(completions.get(0).end()).isEqualTo(typing.length());
    }

    @Test
    void reportsInvalidExpressionsAndParameterCountMismatch() {
        List<StepExpressionAnalysis.Issue> unknown = StepExpressionAnalysis.validate(
                "I have {missing}", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 1);
        assertThat(unknown).singleElement()
                .extracting(StepExpressionAnalysis.Issue::code)
                .isEqualTo("STEP_EXPRESSION_INVALID");

        List<StepExpressionAnalysis.Issue> mismatch = StepExpressionAnalysis.validate(
                "I have {int} {string}", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 1);
        assertThat(mismatch).singleElement()
                .extracting(StepExpressionAnalysis.Issue::code)
                .isEqualTo("STEP_PARAMETER_COUNT_MISMATCH");

        assertThat(StepExpressionAnalysis.validate(
                "I have {int}", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 1)).isEmpty();
    }

    @Test
    void acceptsOneTrailingParameterForTheStepsTableOrDocString() {
        assertThat(StepExpressionAnalysis.validate(
                "submitting payload:", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 1))
                .isEmpty();
        assertThat(StepExpressionAnalysis.validate(
                "{int} copies of:", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 2))
                .isEmpty();

        assertThat(StepExpressionAnalysis.validate(
                "I have {int}", StepType.PatternKind.EXPRESSION, ParameterTypeSchema.defaults(), 3))
                .singleElement()
                .extracting(StepExpressionAnalysis.Issue::code)
                .isEqualTo("STEP_PARAMETER_COUNT_MISMATCH");
    }
}
