package io.github.pickleflow.starter.standalone.scenarios;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.standalone.GuiceScenarios;

import static org.assertj.core.api.Assertions.assertThat;

/** The {@code @orders} scenarios, run with the shop's injector. */
@GuiceScenarios(modules = ShopModule.class)
@Where("@orders")
public class OrderSteps {

    private final Stock stock;
    private final Basket basket;
    private String outcome = "";

    public OrderSteps(Stock stock, Basket basket) {
        this.stock = stock;
        this.basket = basket;
    }

    @When("the customer orders {string}")
    public void order(String item) {
        outcome = stock.available(item) > 0 ? "accepted" : "rejected";
        if ("accepted".equals(outcome)) {
            basket.ordered.add(item);
        }
    }

    @Then("the order is {string}")
    public void outcome(String expected) {
        assertThat(outcome).isEqualTo(expected);
    }
}
