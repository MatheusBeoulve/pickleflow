package io.github.pickleflow.it.cucumbercdi;

import io.cucumber.java.en.Then;
import jakarta.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** No bean-defining annotation: the container adds it as a bean, as cucumber-jakarta-cdi does. */
public class WaiterSteps {
    @Inject
    Belly belly;

    @Then("the waiter counts {int} cukes")
    public void counts(int n) {
        assertEquals(n, belly.getCukes());
    }
}
