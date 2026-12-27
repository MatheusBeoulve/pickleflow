package io.github.pickleflow.starter.cdi.scenarios;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.inject.Inject;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Other glue of the scenario, made from the same container. */
public class StockSteps {

    /** The stocks the scenarios checked, in order. */
    public static final List<Stock> SEEN = new CopyOnWriteArrayList<>();

    private final Stock stock;

    @Inject
    public StockSteps(Stock stock) {
        this.stock = stock;
    }

    @Then("the stock holds {int} of {string}")
    public void holds(int expected, String item) {
        assertThat(stock.available(item)).isEqualTo(expected);
        SEEN.add(stock);
    }
}
