package io.github.pickleflow.runner.junit5;

import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;
import org.opentest4j.TestSkippedException;

import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class AbortedFailuresTest {

    private final AbortedFailures classifier = new AbortedFailures();

    @Test
    void anAssumptionThatDoesNotHoldSkipsAndAnythingElseIsLeftToOthers() {
        assertThat(classifier.classify(new TestAbortedException("not on sundays"))).isEqualTo(Status.SKIPPED);
        assertThat(classifier.classify(new IllegalStateException("broken"))).isNull();
        assertThat(classifier.classify(new TestSkippedException("skipped"))).isNull();
    }

    @Test
    void theRunnerFindsIt() {
        assertThat(ServiceLoader.load(FailureClassifier.class).stream().map(ServiceLoader.Provider::type))
                .contains(AbortedFailures.class);
    }
}
