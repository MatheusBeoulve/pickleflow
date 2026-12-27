package io.github.pickleflow.starter.standalone.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class whose step method the module's interceptor wraps. */
public class AuditedSteps {

    @When("a step class runs an @Audited step")
    @Audited
    public void audited() {
        // what the interceptor records is the call itself
    }

    @Then("the module's interceptor saw the step")
    public void saw() {
        assertThat(InjectionModule.AUDITED).contains("audited");
    }
}
