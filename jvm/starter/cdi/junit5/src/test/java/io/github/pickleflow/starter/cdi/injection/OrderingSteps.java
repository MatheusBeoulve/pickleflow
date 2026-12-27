package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.When;
import jakarta.inject.Inject;

/** A step class placing orders, which fire the container's events. */
public class OrderingSteps {

    private final Ledger ledger;

    @Inject
    public OrderingSteps(Ledger ledger) {
        this.ledger = ledger;
    }

    @When("an order for {string} is placed")
    public void order(String item) {
        ledger.order(item);
    }
}
