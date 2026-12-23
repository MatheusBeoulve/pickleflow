package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** One tree analyzed by languages in turn, as an editor's tree is while the glue around it changes. */
class SharedTreeTest {

    private static final String TEXT = """
            Feature: Cart
              Scenario: Fill
                Given the cart is ready
            """;

    @Test
    void eachLanguageSeesItsOwnAnalysisOfASharedTree() {
        GherkinLanguage knowing = GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .stepType(StepType.of("Cart#ready", StepType.Kind.GIVEN, "the cart is ready"))
                        .build())
                .build();
        GherkinLanguage unknowing = GherkinLanguage.builder().build();
        SyntaxTree tree = GherkinLanguage.builder().build().parse(TEXT);
        int step = TEXT.indexOf("the cart");

        for (int round = 0; round < 2; round++) {
            assertThat(knowing.matchedStepAt(tree, step)).as("round %d", round).isPresent();
            assertThat(unknowing.matchedStepAt(tree, step)).as("round %d", round).isEmpty();
        }
    }
}
