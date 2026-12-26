package io.github.pickleflow.intellij.java.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RunStateUnitTest {

    @Test
    void readsIntelliJsStoredMagnitudes() {
        assertThat(RunState.ofMagnitude(1)).isEqualTo(RunState.PASSED);
        assertThat(RunState.ofMagnitude(3)).isEqualTo(RunState.RUNNING);
        assertThat(RunState.ofMagnitude(6)).isEqualTo(RunState.FAILED);
        assertThat(RunState.ofMagnitude(8)).isEqualTo(RunState.ERROR);
        assertThat(RunState.ofMagnitude(0)).as("skipped").isEqualTo(RunState.NONE);
        assertThat(RunState.ofMagnitude(4)).as("terminated").isEqualTo(RunState.NONE);
        assertThat(RunState.ofMagnitude(5)).as("ignored").isEqualTo(RunState.NONE);
    }

    @Test
    void failsOnAFailedAssertionOrAnError() {
        assertThat(RunState.FAILED.failed()).isTrue();
        assertThat(RunState.ERROR.failed()).isTrue();
        assertThat(RunState.PASSED.failed()).isFalse();
        assertThat(RunState.RUNNING.failed()).isFalse();
        assertThat(RunState.NONE.failed()).isFalse();
    }
}
