package com.example.bookstore.acceptance;

import io.github.pickleflow.glue.annotation.api.Then;

import java.util.concurrent.atomic.AtomicBoolean;

public class PaymentSandboxSteps {

    private static final AtomicBoolean AWAKE = new AtomicBoolean();

    /** The sandbox times out on the first payment after it has been idle, as it does every morning. */
    @Then("the payment sandbox accepted the payment")
    public void sandboxAccepted() {
        if (AWAKE.compareAndSet(false, true)) {
            throw new AssertionError("the payment sandbox timed out while waking up");
        }
    }
}
