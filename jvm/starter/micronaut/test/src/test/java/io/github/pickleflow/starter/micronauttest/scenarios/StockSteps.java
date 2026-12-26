package io.github.pickleflow.starter.micronauttest.scenarios;

import io.github.pickleflow.glue.annotation.api.Then;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Other glue of the scenario, made from the same context. */
public class StockSteps {

    /** What each scenario's stock held of the item it checked, in order. */
    public static final List<Integer> SEEN = new CopyOnWriteArrayList<>();

    private final Stock stock;

    public StockSteps(Stock stock) {
        this.stock = stock;
    }

    @Then("the stock holds {int} of {string}")
    public void holds(int expected, String item) {
        assertThat(stock.available(item)).isEqualTo(expected);
        SEEN.add(expected);
    }
}
