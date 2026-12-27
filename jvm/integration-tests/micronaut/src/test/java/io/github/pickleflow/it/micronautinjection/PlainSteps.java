package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Then;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class with no annotation of Micronaut's, taking a bean through its one constructor. */
public class PlainSteps {

    private final Checkout checkout;

    public PlainSteps(Checkout checkout) {
        this.checkout = checkout;
    }

    @Then("a step class with no Micronaut annotation gets its constructor's bean")
    public void constructorBean() {
        assertThat(checkout).isNotNull();
    }
}
