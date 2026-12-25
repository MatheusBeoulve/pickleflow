package io.github.pickleflow.it.cucumberguice;

import io.cucumber.guice.ScenarioScoped;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import jakarta.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ScenarioScoped
public class BasketSteps {
    private final Basket basket;

    @Inject
    public BasketSteps(Basket basket) {
        this.basket = basket;
    }

    @Given("{word} puts {int} {word} in the basket")
    public void puts(String who, int count, String what) {
        basket.put(who, count);
    }

    @Then("^the basket holds (\\d+) items?$")
    public void holds(int count) {
        assertEquals(count, basket.items());
    }
}
