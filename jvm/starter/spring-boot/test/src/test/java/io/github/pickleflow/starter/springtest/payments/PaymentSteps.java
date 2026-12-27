package io.github.pickleflow.starter.springtest.payments;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The payment steps, made from the context of {@link PaymentScenarios}. */
public class PaymentSteps {

    /** How many times the ledger was checked. */
    public static final AtomicInteger CHECKED = new AtomicInteger();

    private final PaymentScenarios.Ledger ledger;

    public PaymentSteps(PaymentScenarios.Ledger ledger) {
        this.ledger = ledger;
    }

    @When("{int} is paid")
    public void paid(int amount) {
        ledger.book(amount);
    }

    @Then("the ledger holds {int}")
    public void holds(int total) {
        assertThat(ledger.total()).isEqualTo(total);
        CHECKED.incrementAndGet();
    }
}
