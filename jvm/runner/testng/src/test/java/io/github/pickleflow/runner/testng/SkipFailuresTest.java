package io.github.pickleflow.runner.testng;

import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;
import org.testng.SkipException;

import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class SkipFailuresTest {

    private final SkipFailures classifier = new SkipFailures();

    @Test
    void aSkipExceptionSkipsUnlessItSaysItIsNoSkip() {
        SkipException noSkip = new SkipException("past its time") {
            @Override
            public boolean isSkip() {
                return false;
            }
        };

        assertThat(classifier.classify(new SkipException("not on sundays"))).isEqualTo(Status.SKIPPED);
        assertThat(classifier.classify(noSkip)).isNull();
        assertThat(classifier.classify(new IllegalStateException("broken"))).isNull();
    }

    @Test
    void theRunnerFindsIt() {
        assertThat(ServiceLoader.load(FailureClassifier.class).stream().map(ServiceLoader.Provider::type))
                .contains(SkipFailures.class);
    }
}
