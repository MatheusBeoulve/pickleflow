package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class taking a property through its constructor. */
public class ConstructorSteps {

    private final String greeting;
    private final Greeter formal;

    public ConstructorSteps(@Value("${injection.greeting}") String greeting, @Qualifier("formal") Greeter formal) {
        this.greeting = greeting;
        this.formal = formal;
    }

    @Then("a step class gets its @Value constructor parameter")
    public void valueParameter() {
        assertThat(greeting).isEqualTo("hello");
    }

    @Then("a step class gets the bean its @Qualifier constructor parameter names")
    public void qualifierParameter() {
        assertThat(formal.greeting()).isEqualTo("Good day");
    }
}
