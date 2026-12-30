package io.github.pickleflow.compat.cucumber.runtime;

import io.cucumber.core.runner.SkipStepException;
import io.cucumber.java.PendingException;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class CucumberFailuresTest {

    private final CucumberFailures classifier = new CucumberFailures();

    @Test
    void whatCucumberHoldsPendingIsPendingAndAnythingElseIsLeftToOthers() {
        assertThat(classifier.classify(new PendingException("later"))).isEqualTo(Status.PENDING);
        assertThat(classifier.classify(new IllegalStateException("broken"))).isNull();
    }

    @Test
    void aStepSkipOfALibraryPatchingCucumbersRunnerSkipsThatStepAloneKnownByName() {
        SkipStepException skip = new SkipStepException();

        assertThat(classifier.classify(skip)).isEqualTo(Status.SKIPPED);
        assertThat(classifier.skipsAlone(skip)).isTrue();
        assertThat(classifier.skipsAlone(new IllegalStateException("broken"))).isFalse();
        assertThat(classifier.skipsAlone(new PendingException("later"))).isFalse();
    }

    @Test
    void theRunnerFindsIt() {
        assertThat(ServiceLoader.load(FailureClassifier.class).stream().map(ServiceLoader.Provider::type))
                .contains(CucumberFailures.class);
    }
}
