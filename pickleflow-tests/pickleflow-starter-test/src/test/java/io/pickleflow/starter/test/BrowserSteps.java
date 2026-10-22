package io.pickleflow.starter.test;

import io.pickleflow.lang.en.When;
import io.pickleflow.processor.api.Glue;

import static org.assertj.core.api.Assertions.assertThat;

@Glue
public class BrowserSteps {

    private final BrowserSession session;

    public BrowserSteps(BrowserSession session) {
        this.session = session;
    }

    @When("the shopper opens the checkout page")
    void openCheckoutPage() {
        assertThat(session.browser()).isEqualTo("chrome");
        assertThat(session.workerId()).isBetween(1, 2);
    }
}
