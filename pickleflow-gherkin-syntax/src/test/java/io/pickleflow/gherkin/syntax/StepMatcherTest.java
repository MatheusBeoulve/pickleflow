package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepMatcherTest {

    private static final List<ParameterTypeSchema> CENTS =
            List.of(ParameterTypeSchema.of("cents", List.of("(\\d+)", "0"), "int"));

    @Test
    void capturesNameEachParameterTypeInOrder() {
        assertThat(StepMatcher.captures(
                step("a cart worth {int} item(s) named {string} in USD/EUR"), List.of()))
                .containsExactly("int", "string");
        assertThat(StepMatcher.captures(step("total is {cents} and {} remains"), CENTS))
                .containsExactly("cents", "");
        assertThat(StepMatcher.captures(
                StepType.regex("s", StepType.Kind.GIVEN, "^the user has (\\d+) coin(s)?$"), List.of()))
                .containsExactly("", "");
    }

    @Test
    void capturedPatternsMatchTheirSteps() {
        StepMatcher matcher = StepMatcher.of(List.of(step("total is {cents} and {} remains")), CENTS);

        List<StepMatcher.Match> matches = matcher.match(StepKeyword.GIVEN, "total is 250 and nothing remains", 0);

        assertThat(matches).singleElement().satisfies(match -> assertThat(match.arguments())
                .extracting(StepMatcher.ArgumentSpan::offset)
                .containsExactly(9, 17));
    }

    @Test
    void capturesReportWhyAPatternCannotCompile() {
        assertThatThrownBy(() -> StepMatcher.captures(step("a {missing} step"), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown parameter type '{missing}'");
        assertThatThrownBy(() -> StepMatcher.captures(step("unclosed {int step"), List.of()))
                .hasMessageContaining("Unclosed '{'");
        assertThatThrownBy(() -> StepMatcher.captures(step("unclosed (opt step"), List.of()))
                .hasMessageContaining("Unclosed '('");
        assertThatThrownBy(() -> StepMatcher.captures(step("stray ) here"), List.of()))
                .hasMessageContaining("Unmatched ')'");
        assertThatThrownBy(() -> StepMatcher.captures(
                StepType.regex("s", StepType.Kind.GIVEN, "^broken [regex"), List.of()))
                .hasMessageContaining("Invalid regular expression");
    }

    @Test
    void matcherNeverMatchesWhatCannotCompile() {
        StepMatcher matcher = StepMatcher.of(List.of(step("a {missing} step")), List.of());

        assertThat(matcher.match(StepKeyword.GIVEN, "a {missing} step", 0)).isEmpty();
    }

    private static StepType step(String pattern) {
        return StepType.of("s", StepType.Kind.GIVEN, pattern);
    }
}
