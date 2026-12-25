package io.github.pickleflow.it.cucumberguice;

import io.cucumber.guice.ScenarioScoped;
import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.en.Then;
import jakarta.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ScenarioScoped
public class TillHooks {
    private final Till till;

    @Inject
    public TillHooks(Till till) {
        this.till = till;
    }

    @Before
    public void openTill() {
        till.open();
    }

    @After
    public void closeTill() {
        till.close();
    }

    @Then("the till counted this scenario once")
    public void countedOnce() {
        assertEquals(1, till.running());
    }
}
