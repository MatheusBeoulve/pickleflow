package tck.contexts;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.platform.api.ConfiguredBy;

/** A configurer that adds to a scenario's context: made by its no-argument constructor, any number apply. */
@ConfiguredBy(AuditConfigurer.class)
public class AuditSteps {

    @Then("it is audited")
    public void audited() {}
}
