package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StepSnippetsTest {

    @Test
    void infersPatternMethodNameAndTypedParametersFromStep() {
        String source = """
                Feature: Cart
                  Scenario: Purchase
                    Given user "alice" opens catalog
                    And adds 3 items weighing 1.5 kg:
                      | sku |
                      | A1  |
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(source);
        StepSnippets.Skeleton skeleton = GherkinLanguage.standard()
                .stepSnippetAt(tree, source.indexOf("adds"))
                .orElseThrow();

        assertThat(skeleton.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(skeleton.pattern()).isEqualTo("adds {int} items weighing {double} kg:");
        assertThat(skeleton.words()).containsExactly("adds", "items", "weighing", "kg");
        assertThat(skeleton.parameters()).containsExactly(
                new StepSnippets.Parameter("arg1", StepSnippets.ParameterKind.INT),
                new StepSnippets.Parameter("arg2", StepSnippets.ParameterKind.DECIMAL),
                new StepSnippets.Parameter("table", StepSnippets.ParameterKind.DATA_TABLE));
    }

    @Test
    void infersStringCaptureAndDocString() {
        StepSnippets.Skeleton skeleton = StepSnippets.forStep(
                StepType.Kind.WHEN, "I send \"hello\" payload", StepType.Argument.DOC_STRING);
        assertThat(skeleton.pattern()).isEqualTo("I send {string} payload");
        assertThat(skeleton.words()).containsExactly("i", "send", "payload");
        assertThat(skeleton.parameters()).containsExactly(
                new StepSnippets.Parameter("arg1", StepSnippets.ParameterKind.STRING),
                new StepSnippets.Parameter("docstring", StepSnippets.ParameterKind.DOC_STRING));
    }
}
