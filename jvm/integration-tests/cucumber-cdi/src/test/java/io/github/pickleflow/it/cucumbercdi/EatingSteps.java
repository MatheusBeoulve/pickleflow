package io.github.pickleflow.it.cucumbercdi;

import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ApplicationScoped
public class EatingSteps {
    @Inject
    Belly belly;

    private int bellyAtStart;

    @Before
    public void rememberBelly() {
        bellyAtStart = belly.number();
    }

    @Given("I eat {int} more cukes")
    public void addCukes(int n) {
        belly.setCukes(belly.getCukes() + n);
    }

    @Then("the belly was made in this scenario's container")
    public void madeHere() {
        assertEquals(bellyAtStart, belly.number());
    }
}
