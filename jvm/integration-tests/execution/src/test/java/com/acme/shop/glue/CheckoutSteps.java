package com.acme.shop.glue;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.support.ShoppingSession;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Transpose;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Publisher;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

/**
 * Checkout, conversion, disambiguation, and retry steps written in idiomatic PickleFlow style.
 */
public class CheckoutSteps {

    private final ShoppingSession session;
    private final RunRecorder recorder;
    private final Publisher publisher;
    private String lastDispatch = "";
    private Duration lastTimeout = Duration.ZERO;
    private String lastDiscount = "";
    private double lastPrice;

    public CheckoutSteps(ShoppingSession session, RunRecorder recorder, Publisher publisher) {
        this.session = session;
        this.recorder = recorder;
        this.publisher = publisher;
    }

    @Given("the shopper checks out {sku}")
    public void checkout(ShopConverters.Sku sku) {
        session.addItem(sku.code());
    }

    @When("submitting payload:")
    public void submitJson(ShopConverters.JsonPayload payload) {
        session.addNote(payload.body());
    }

    @When("an unstable payment gateway succeeds on attempt {int}")
    public void unstableGateway(int succeedOn) {
        int attempt = recorder.nextFlakyAttempt();
        recorder.record("gateway:attempt:" + attempt);
        if (attempt < succeedOn) {
            throw new AssertionError("Gateway transient failure #" + attempt);
        }
    }

    @When("pricing {float} units for {int} cycles")
    public void pricing(double amount, long cycles) {
        this.lastPrice = amount * cycles;
    }

    @When("loading transposed profile:")
    public void transposedProfile(@Transpose ShopConverters.CustomerProfile profile) {
        session.addNote(profile.name() + "/" + profile.tier());
    }

    @When("the gateway timeout is {} seconds")
    public void gatewayTimeout(Duration duration) {
        this.lastTimeout = duration;
    }

    @When("dispatch envelope")
    public void dispatchEmpty() {
        this.lastDispatch = "none";
    }

    @When("dispatch envelope")
    public void dispatchEnvelope(ShopConverters.Envelope envelope) {
        this.lastDispatch = envelope.kind() + ":" + envelope.content();
    }

    @When(value = "^apply(?: (\\d+)%)? voucher(?: (\\w+) at (\\d+(?:\\.\\d+)?))?$",
            patternKind = StepType.PatternKind.REGEX)
    public void applyVoucher(@Nullable Integer percent, @Nullable String code, @Nullable BigDecimal bonus) {
        this.lastDiscount = percent + ":" + code + ":" + bonus;
    }

    @Then("the checkout completes for tenant {word}")
    public void verifyTenant(String expected) {
        publisher.publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("tenant " + expected)));
        if (!session.tenant().equals(expected)) {
            throw new AssertionError("Expected tenant " + expected + ", got " + session.tenant());
        }
        recorder.record("checked-out:" + expected);
    }

    @Then("the conversion summary contains {string}")
    public void verifyConversionSummary(String expected) {
        String actual = lastPrice + "|" + lastTimeout + "|" + lastDispatch + "|" + lastDiscount
                + "|" + String.join(",", session.notes());
        if (!actual.contains(expected)) {
            throw new AssertionError("Expected '" + expected + "' in '" + actual + "'");
        }
    }
}
