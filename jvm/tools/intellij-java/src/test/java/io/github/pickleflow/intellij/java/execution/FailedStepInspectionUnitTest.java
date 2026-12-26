package io.github.pickleflow.intellij.java.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FailedStepInspectionUnitTest {

    @Test
    void marksTheStepWrittenAsItRan() {
        assertThat(FailedStepInspection.ranAs("Given a cart that fails", "Given a cart that fails")).isTrue();
        assertThat(FailedStepInspection.ranAs("Given a cart that fails", "Given a cart that passes")).isFalse();
        assertThat(FailedStepInspection.ranAs("When a cart that fails", "Given a cart that fails")).isFalse();
    }

    @Test
    void marksAnOutlinesStepARowOfItsExamplesFailed() {
        assertThat(FailedStepInspection.ranAs("Given a cart with <count> items", "Given a cart with 2 items"))
                .isTrue();
        assertThat(FailedStepInspection.ranAs("Given <who> pays <amount> in <currency>", "Given Ann pays 3.50 in EUR"))
                .isTrue();
        assertThat(FailedStepInspection.ranAs("Given a cart with <count> items", "Given a basket with 2 items"))
                .isFalse();
    }

    @Test
    void readsTheStepsTextLiterally() {
        assertThat(FailedStepInspection.ranAs("Given a price of $5 (net) <x>", "Given a price of $5 (net) 1"))
                .isTrue();
        assertThat(FailedStepInspection.ranAs("Given a.b", "Given axb")).isFalse();
    }
}
