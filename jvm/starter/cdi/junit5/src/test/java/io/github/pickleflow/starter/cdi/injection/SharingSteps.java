package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class sharing the scenario's other glue. */
public class SharingSteps {

    @Inject
    @Nullable InjectionScenarios scenarios;

    @Then("another step class reads {string} from the @CdiScenarios class's glue")
    public void readsNote(String note) {
        assertThat(scenarios).isNotNull();
        assertThat(scenarios.note()).isEqualTo(note);
    }
}
