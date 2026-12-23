package io.github.pickleflow.gherkin.model.step;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StepTypeArgumentTest {

    @Test
    void resolvesTrailingArgumentAcrossCombinations() {
        assertThat(StepType.Argument.resolve(true, false, false, false, false, false))
                .isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(StepType.Argument.resolve(true, false, true, false, false, false))
                .isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(StepType.Argument.resolve(false, true, false, false, false, false))
                .isEqualTo(StepType.Argument.DOC_STRING);
        assertThat(StepType.Argument.resolve(false, true, true, false, false, false))
                .isNull();
        assertThat(StepType.Argument.resolve(false, false, true, true, false, false))
                .isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(StepType.Argument.resolve(false, false, true, false, false, true))
                .isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(StepType.Argument.resolve(false, false, true, false, true, false))
                .isNull();
        assertThat(StepType.Argument.resolve(false, false, false, true, true, false))
                .isEqualTo(StepType.Argument.ANY);
        assertThat(StepType.Argument.resolve(false, false, false, true, false, false))
                .isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(StepType.Argument.resolve(false, false, false, false, true, false))
                .isEqualTo(StepType.Argument.DOC_STRING);
        assertThat(StepType.Argument.resolve(false, false, false, false, false, true))
                .isEqualTo(StepType.Argument.ANY);
        assertThat(StepType.Argument.resolve(false, false, false, false, false, false))
                .isNull();
    }
}
