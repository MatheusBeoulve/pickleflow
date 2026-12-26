package io.github.pickleflow.starter.micronauttest.scenarios;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.micronaut.test.MicronautScenarios;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;

/** What the {@code @orders} scenarios run as tests of, with a mock stock. */
@MicronautScenarios
@Where("@orders")
@MicronautTest(transactional = false)
public class OrderSteps {

    @Inject
    Orders orders;
    @Inject
    Stock stock;
    private String outcome = "";

    @MockBean(WarehouseStock.class)
    Stock stock() {
        return new StubStock();
    }

    @Given("{string} is in stock")
    public void inStock(String item) {
        ((StubStock) stock).stock(item);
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
