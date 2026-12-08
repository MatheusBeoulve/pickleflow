package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StepExpressionAnalysisTest {

    @Test
    void highlightsParametersAndCompletesInsideBraces() {
        String pattern = "I have {int} book(s)/item(s)";
        List<StepExpressionAnalysis.Highlight> highlights = StepExpressionAnalysis.highlights(pattern);
        assertThat(highlights).extracting(StepExpressionAnalysis.Highlight::kind)
                .contains(StepExpressionAnalysis.HighlightKind.PARAMETER,
                        StepExpressionAnalysis.HighlightKind.OPTIONAL,
                        StepExpressionAnalysis.HighlightKind.ALTERNATIVE);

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
