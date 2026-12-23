package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MatchedStepAtTest {

    @Test
    void findsMatchedStepAtOffsetAndSkipsUnmatchedOrNonStepOffsets() {
        StepType givenItems = StepType.of("steps#items", StepType.Kind.GIVEN, "I have {int} items");
        StepType whenCheckout = StepType.of("steps#checkout", StepType.Kind.WHEN, "I check out");
        GherkinLanguage language = GherkinLanguage.builder()
                .stepTypes(List.of(givenItems, whenCheckout))
                .build();
        String text = """
                Feature: Cart
                  Scenario: Buy
                    Given I have 3 items
                    When I do something unimplemented

                  Scenario Outline: Bulk
                    Given I have <count> items
                    When I check out

                    Examples:
                      | count |
                      | 5     |
                """;
        SyntaxTree tree = language.parse(text);

        Optional<StepMatcher.Match> givenMatch = language.matchedStepAt(tree, text.indexOf("3 items"));
        assertThat(givenMatch).isPresent();
        assertThat(givenMatch.get().stepType().id()).isEqualTo("steps#items");

        int givenEnd = text.indexOf("3 items") + "3 items".length();
        assertThat(language.matchedStepAt(tree, givenEnd))
                .map(m -> m.stepType().id())
                .contains("steps#items");

        assertThat(language.matchedStepAt(tree, text.indexOf("unimplemented"))).isEmpty();

        Optional<StepMatcher.Match> outlineMatch = language.matchedStepAt(tree, text.indexOf("<count>"));
        assertThat(outlineMatch).isPresent();
        assertThat(outlineMatch.get().stepType().id()).isEqualTo("steps#items");

        assertThat(language.matchedStepAt(tree, text.indexOf("Feature: Cart"))).isEmpty();
        assertThat(language.matchedStepAt(tree, -1)).isEmpty();
        assertThat(language.matchedStepAt(tree, text.length() + 1)).isEmpty();
    }
}
