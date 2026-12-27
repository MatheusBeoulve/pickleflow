package io.github.pickleflow.starter.standalone.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class sharing the scenario's other glue and the module's singleton. */
public class SharingSteps {

    private final InjectionScenarios scenarios;
    private final Ledger ledger;

    public SharingSteps(InjectionScenarios scenarios, Ledger ledger) {
        this.scenarios = scenarios;
        this.ledger = ledger;
    }

    @Then("another step class reads {string} from the @GuiceScenarios class's glue")
    public void readsNote(String note) {
        assertThat(scenarios.note()).isEqualTo(note);
    }

    @When("a step class writes {string} to the ledger")
    public void writes(String entry) {
        ledger.entries.add(entry);
    }

    @Then("another step class's ledger holds {string}")
    public void holds(String entry) {
        assertThat(ledger.entries).contains(entry);
    }
}
