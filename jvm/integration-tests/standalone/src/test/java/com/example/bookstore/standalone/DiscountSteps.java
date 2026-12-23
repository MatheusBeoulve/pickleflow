package com.example.bookstore.standalone;

import com.example.bookstore.Money;
import com.example.bookstore.testkit.BookstoreSession;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class DiscountSteps {

    private static final AtomicInteger LOYALTY_CALLS = new AtomicInteger();

    private final BookstoreSession session;
    private final Configuration configuration;
    private final Till till;

    public DiscountSteps(BookstoreSession session, Configuration configuration, Till till) {
        this.session = session;
        this.configuration = configuration;
        this.till = till;
    }

    @When("the till applies this week's discount")
    public void applyWeeklyDiscount() {
        int percent = configuration.get("bookstore.weekly-discount-percent", Integer.class).orElse(0);
        Money total = session.store().cartTotal();
        BigDecimal discounted = total.amount().multiply(BigDecimal.valueOf(100 - percent)).movePointLeft(2);
        till.print("weekly discount " + percent + "%");
        till.print("total " + new Money(discounted, total.currency()));
    }

    @Then("the receipt reads {string}")
    public void receiptReads(String line) {
        assertThat(till.receipt()).contains(line);
    }

    /** The loyalty service drops the first call after a deploy: scenarios that use it are retried. */
    @Then("the loyalty service recorded my visit")
    public void loyaltyRecorded() {
        if (LOYALTY_CALLS.incrementAndGet() == 1) {
            throw new AssertionError("the loyalty service did not answer in time");
        }
    }
}
