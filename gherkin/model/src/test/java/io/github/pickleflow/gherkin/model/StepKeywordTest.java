package io.github.pickleflow.gherkin.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepKeywordTest {

    @Test
    void readsKeywordsIgnoringCaseAndSurroundingSpaces() {
        assertThat(StepKeyword.fromString("Given")).isEqualTo(StepKeyword.GIVEN);
        assertThat(StepKeyword.fromString(" then ")).isEqualTo(StepKeyword.THEN);
        assertThat(StepKeyword.fromString("BUT")).isEqualTo(StepKeyword.BUT);
        assertThat(StepKeyword.fromString(" * ")).isEqualTo(StepKeyword.STAR);
    }

    @Test
    void printsAsWritten() {
        assertThat(StepKeyword.WHEN).hasToString("When");
        assertThat(StepKeyword.STAR.getValue()).isEqualTo("*");
    }

    @Test
    void refusesWhatIsNoKeyword() {
        assertThatThrownBy(() -> StepKeyword.fromString("Soit")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'Soit'");
        assertThatThrownBy(() -> StepKeyword.fromString("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StepKeyword.fromString(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
