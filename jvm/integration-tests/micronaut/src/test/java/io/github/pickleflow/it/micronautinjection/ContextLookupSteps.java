package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.micronaut.context.ApplicationContext;
import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A step class asking the context for glue: glue with no bean definition of its own is no bean of the context, and
 * one Micronaut has a definition of, with no scope, the context makes anew, not the scenario's.
 */
public class ContextLookupSteps {

    @Inject
    ApplicationContext context;

    @Then("the context has no step class without a bean definition to give")
    public void noPlainStepClass() {
        assertThat(context.findBean(PlainSteps.class)).isEmpty();
    }

    @Then("the context gives a new object of a step class with a bean definition, not the scenario's")
    public void newObject() {
        assertThat(context.getBean(ContextLookupSteps.class)).isNotSameAs(this);
    }
}
