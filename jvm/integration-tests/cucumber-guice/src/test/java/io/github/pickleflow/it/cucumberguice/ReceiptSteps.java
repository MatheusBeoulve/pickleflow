package io.github.pickleflow.it.cucumberguice;

import io.cucumber.guice.ScenarioScoped;
import io.cucumber.java.en.Then;
import jakarta.inject.Inject;
import jakarta.inject.Provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

@ScenarioScoped
public class ReceiptSteps {
    private final Basket basket;
    private final Provider<Coupon> coupons;
    private final Greeting greeting;

    @Inject
    public ReceiptSteps(Basket basket, Provider<Coupon> coupons, Greeting greeting) {
        this.basket = basket;
        this.coupons = coupons;
        this.greeting = greeting;
    }

    @Then("the receipt greets {string}")
    public void greets(String text) {
        assertEquals(text, greeting.text());
    }

    @Then("the receipt reads {string}")
    public void reads(String receipt) {
        int items = basket.items();
        assertEquals(receipt, items + (items == 1 ? " item" : " items") + " for " + basket.owner());
    }

    @Then("two coupons provided are different")
    public void couponsDiffer() {
        assertNotSame(coupons.get(), coupons.get());
    }
}
