package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.inject.Inject;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class placing orders and listening to the application's events. */
public class EventSteps {

    @Inject
    Orders orders;

    private final List<String> heard = new ArrayList<>();

    @EventListener
    void on(OrderPlaced placed) {
        heard.add(placed.item());
    }

    @When("an order for {string} is placed")
    public void place(String item) throws SQLException {
        orders.place(item);
    }

    @Then("a step class's @EventListener method heard {string}")
    public void heard(String item) {
        assertThat(heard).containsExactly(item);
    }

    @Given("no orders are stored")
    public void noneStored() throws SQLException {
        assertThat(orders.count()).isZero();
    }

    @Then("{int} order is stored")
    public void stored(int count) throws SQLException {
        assertThat(orders.count()).isEqualTo(count);
    }
}
