package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Named;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class taking a property and a named bean through its constructor. */
public class ConstructorSteps {

    private final String greeting;
    private final Greeter formal;

    public ConstructorSteps(@Value("${injection.greeting}") String greeting, @Named("formal") Greeter formal) {
        this.greeting = greeting;
        this.formal = formal;
    }

    @Then("a step class gets its @Value constructor parameter")
    public void valueParameter() {
        assertThat(greeting).isEqualTo("hello");
    }

    @Then("a step class gets the bean its @Named constructor parameter names")
    public void namedParameter() {
        assertThat(formal.greeting()).isEqualTo("Good day");
    }
}
