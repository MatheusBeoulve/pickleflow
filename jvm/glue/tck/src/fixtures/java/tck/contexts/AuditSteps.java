package tck.contexts;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.platform.api.ConfiguredBy;

/**
 * A configurer that adds to a scenario's context: made by its no-argument constructor, any number apply. Its mocks
 * belong on the class giving the context, which reads them.
 */
@ConfiguredBy(AuditConfigurer.class)
public class AuditSteps {

    @Mock
    Object ledger;

    @Mock
    Object clock() {
        return new Object();
    }

    @Then("it is audited")
    public void audited() {}
}
