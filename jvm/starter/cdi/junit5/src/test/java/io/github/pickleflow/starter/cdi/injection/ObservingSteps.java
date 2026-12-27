package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.enterprise.event.Observes;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class observing the container's events. */
public class ObservingSteps {

    private final List<String> heard = new ArrayList<>();

    void on(@Observes OrderPlaced placed) {
        heard.add(placed.item());
    }

    @Given("a step class observes the orders")
    public void observing() {
        assertThat(heard).isEmpty();
    }

    @Then("a step class's observer method heard {string}")
    public void heard(String item) {
        assertThat(heard).containsExactly(item);
    }
}
