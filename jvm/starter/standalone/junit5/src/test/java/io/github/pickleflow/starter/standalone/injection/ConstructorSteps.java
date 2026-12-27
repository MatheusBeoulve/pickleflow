package io.github.pickleflow.starter.standalone.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class taking named bindings through its constructor. */
public class ConstructorSteps {

    private final Greeter formal;
    private final String greeting;

    @Inject
    public ConstructorSteps(@Named("formal") Greeter formal, @Named("injection.greeting") String greeting) {
        this.formal = formal;
        this.greeting = greeting;
    }

    @Then("a step class gets the binding its @Named constructor parameter names")
    public void namedParameter() {
        assertThat(formal).isEqualTo(new Greeter("Good day"));
        assertThat(greeting).isEqualTo("hello");
    }
}
