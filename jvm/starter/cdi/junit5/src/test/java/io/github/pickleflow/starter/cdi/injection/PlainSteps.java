package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Then;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class with no annotation of CDI's, taking a bean through its one constructor. */
public class PlainSteps {

    private final Ledger ledger;

    public PlainSteps(Ledger ledger) {
        this.ledger = ledger;
    }

    @Then("a step class with no CDI annotation gets its constructor's bean")
    public void constructorBean() {
        assertThat(ledger).isNotNull();
    }
}
