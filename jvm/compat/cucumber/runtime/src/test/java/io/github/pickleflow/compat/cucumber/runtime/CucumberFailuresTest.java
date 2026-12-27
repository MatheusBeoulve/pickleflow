package io.github.pickleflow.compat.cucumber.runtime;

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
    void theRunnerFindsIt() {
        assertThat(ServiceLoader.load(FailureClassifier.class).stream().map(ServiceLoader.Provider::type))
                .contains(CucumberFailures.class);
    }
}
