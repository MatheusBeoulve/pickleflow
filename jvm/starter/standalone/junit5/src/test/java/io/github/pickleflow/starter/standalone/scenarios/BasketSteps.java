package io.github.pickleflow.starter.standalone.scenarios;

import io.github.pickleflow.glue.annotation.api.Then;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Other glue of the scenario, sharing its basket. */
public class BasketSteps {

    /** The baskets the scenarios checked, in order. */
    public static final List<Basket> SEEN = new CopyOnWriteArrayList<>();

    private final Basket basket;

    public BasketSteps(Basket basket) {
        this.basket = basket;
    }

    @Then("the basket holds {int} of what was ordered")
    public void holds(int count) {
        assertThat(basket.ordered).hasSize(count);
        SEEN.add(basket);
    }
}
