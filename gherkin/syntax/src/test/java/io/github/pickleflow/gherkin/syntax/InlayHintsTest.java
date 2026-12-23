package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class InlayHintsTest {

    @Test
    void producesStepParameterAndInheritedTagHints() {
        StepType addItems = StepType.of("s1", StepType.Kind.GIVEN, "I add {int} items",
                List.of(StepType.Parameter.of("quantity", "int")),
                StepType.Argument.NONE, "Add items");
        GherkinLanguage language = GherkinLanguage.builder()
                .stepTypes(List.of(addItems))
                .build();
        String text = """
                @smoke @owner
                Feature: Cart
                  @owner
                  Scenario: Add to cart
                    Given I add 3 items
                """;

        SyntaxTree tree = language.parse(text);
        List<InlayHints.Hint> hints = language.inlayHints(tree);

        assertThat(hints).extracting(InlayHints.Hint::kind, InlayHints.Hint::label)
                .containsExactlyInAnyOrder(
                        tuple(InlayHints.Kind.INHERITED_TAG, "@smoke"),
                        tuple(InlayHints.Kind.STEP_PARAMETER, "quantity:"));
    }

    @Test
    void inheritedTagsNeedNoStepDefinitionsAndFollowRules() {
        String text = """
                @smoke
                Feature: Cart
                  Scenario: Before any rule
                    Given a step

                  @cart @smoke
                  Rule: Checkout
                    @cart
                    Scenario: Pay
                      Given a step
                """;
        SyntaxTree tree = GherkinLanguage.builder().build().parse(text);

        assertThat(InlayHints.inheritedTags(tree))
                .extracting(hint -> text.substring(0, hint.offset()).lines().count() - 1, InlayHints.Hint::label,
                        InlayHints.Hint::tooltip)
                .containsExactly(
                        tuple(2L, "@smoke", "Inherited from Feature"),
                        tuple(8L, "@smoke", "Inherited from Feature"));
    }
}
