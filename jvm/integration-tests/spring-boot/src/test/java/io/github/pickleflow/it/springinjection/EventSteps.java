package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.test.context.event.ApplicationEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class placing orders and listening to the application's events. */
public class EventSteps {

    @Autowired
    Orders orders;

    @Autowired
    ApplicationEvents events;

    private final List<String> heard = new ArrayList<>();

    @EventListener
    void on(OrderPlaced placed) {
        heard.add(placed.item());
    }

    @EventListener(condition = "#a0.item() == 'cake'")
    @Order(1)
    OrderShipped ship(OrderPlaced placed) {
        heard.add("ship " + placed.item());
        return new OrderShipped(placed.item());
    }

    @EventListener(condition = "#a0.item() == 'gift'")
    @Order(2)
    List<OrderShipped> wrap(OrderPlaced placed) {
        heard.add("wrap " + placed.item());
        return List.of(new OrderShipped(placed.item()), new OrderShipped(placed.item() + " card"));
    }

    @EventListener(condition = "#a0.item() == 'later'")
    @Order(3)
    CompletionStage<OrderShipped> promise(OrderPlaced placed) {
        heard.add("promise " + placed.item());
        return CompletableFuture.completedFuture(new OrderShipped(placed.item()));
    }

    @EventListener
    void shipped(OrderShipped shipped) {
        heard.add("shipped " + shipped.item());
    }

    @When("an order for {string} is placed")
    public void place(String item) {
        orders.place(item);
    }

    @Then("another step class sees {int} recorded OrderPlaced event")
    public void recorded(int count) {
        assertThat(events.stream(OrderPlaced.class)).hasSize(count);
    }

    @Then("a step class's @EventListener method heard {string}")
    public void heard(String item) {
        assertThat(heard).containsExactly(item);
    }

    @Then("a step class's @EventListener methods heard, in order, {string}")
    public void heardInOrder(String items) {
        assertThat(heard).containsExactly(items.split(", "));
    }

    @Given("no orders are stored")
    public void noneStored() {
        assertThat(orders.count()).isZero();
    }

    @Then("{int} order is stored")
    public void stored(int count) {
        assertThat(orders.count()).isEqualTo(count);
    }
}
