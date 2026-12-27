package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class whose step method an interceptor of the container wraps. */
public class AuditedSteps {

    @When("a step class runs an @Audited step")
    @Audited
    public void audited() {
        // what the interceptor records is the call itself
    }

    @Then("the container's interceptor saw the step")
    public void saw() {
        assertThat(AuditInterceptor.AUDITED).contains("audited");
    }
}
