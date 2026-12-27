package io.github.pickleflow.it.cucumberparity;

import io.cucumber.java.After;
import io.cucumber.java.AfterAll;
import io.cucumber.java.Before;
import io.cucumber.java.BeforeAll;
import io.cucumber.java.Scenario;

import java.nio.charset.StandardCharsets;

/**
 * Hooks of the parity suite that share no state with the steps: around the whole run, and those attaching and
 * logging. The hooks a step checks are {@link TillSteps}'s, sharing its state.
 */
public class TillHooks {

    private static int runs;

    @BeforeAll
    public static void openShop() {
        runs++;
    }

    @AfterAll
    public static void closeShop() {
        if (runs != 1) {
            throw new IllegalStateException("@BeforeAll ran " + runs + " times");
        }
    }

    @Before(value = "@logged", order = 1)
    public void logBefore(Scenario scenario) {
        scenario.log("before the scenario");
    }

    @After(value = "@logged", order = 1)
    public void attachAfter(Scenario scenario) {
        scenario.attach("the till's state".getBytes(StandardCharsets.UTF_8), "text/plain", "till");
    }
}
