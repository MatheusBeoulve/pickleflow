package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** A step class sharing the test instance and its mock. */
public class SharingSteps {

    @Autowired
    InjectionScenarios scenarios;

    @Autowired
    PaymentGateway gateway;

    @Autowired
    Checkout checkout;

    @Then("another step class reads {string} from the test instance")
    public void readsNote(String note) {
        assertThat(scenarios.note()).isEqualTo(note);
    }

    @Given("the payment gateway mock answers its default")
    public void answersDefault() {
        assertThat(gateway.pay("tea")).as("a mock unstubbed by the scenarios before").isFalse();
    }

    @When("another step class stubs the payment gateway to approve")
    public void approves() {
        when(gateway.pay(anyString())).thenReturn(true);
    }

    @Then("the checkout approves")
    public void checkoutApproves() {
        assertThat(checkout.buy("tea")).isTrue();
    }

    @When("another step class stubs the payment gateway to decline")
    public void declines() {
        when(gateway.pay(anyString())).thenReturn(false);
    }

    @Then("the checkout declines")
    public void checkoutDeclines() {
        assertThat(checkout.buy("tea")).isFalse();
    }
}
