package io.github.pickleflow.starter.cdi.scenarios;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.cdi.CdiScenarios;
import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;

/** What the {@code @orders} scenarios run with: a container of their own, with the shelf's stock selected. */
@CdiScenarios(discovery = false, beanClasses = {Orders.class, WarehouseStock.class, ShelfStock.class},
        alternatives = ShelfStock.class)
@Where("@orders")
public class OrderSteps {

    private final Orders orders;
    private final Stock stock;
    private String outcome = "";

    @Inject
    public OrderSteps(Orders orders, Stock stock) {
        this.orders = orders;
        this.stock = stock;
    }

    @Given("{string} is in stock")
    public void inStock(String item) {
        stock.stock(item);
    }

    @When("the customer orders {string}")
    public void order(String item) {
        outcome = orders.place(item);
    }

    @Then("the order is {string}")
    public void outcome(String expected) {
        assertThat(outcome).isEqualTo(expected);
    }
}
