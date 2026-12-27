package tck.contexts;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.platform.api.ConfiguredBy;

/**
 * A configurer that adds to a scenario's context: made by its no-argument constructor, any number apply. Its mocks,
 * and the settings and test annotations on the class, belong on the class giving the context, which reads them; a
 * setting on a field is injected.
 */
@ConfiguredBy(AuditConfigurer.class)
@Setting
@ShopTest
public class AuditSteps {

    @Setting
    Object currency;

    @Mock
    Object ledger;

    @Mock
    Object clock() {
        return new Object();
    }

    @Then("it is audited")
    public void audited() {}
}
