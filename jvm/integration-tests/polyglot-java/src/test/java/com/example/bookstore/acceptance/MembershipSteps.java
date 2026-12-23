package com.example.bookstore.acceptance;

import com.example.bookstore.Bookstore;
import com.example.bookstore.Money;
import com.example.bookstore.acceptance.support.Reader;
import com.example.bookstore.testkit.BookstoreSession;
import io.github.pickleflow.glue.annotation.api.Then;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

public class MembershipSteps {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final Reader reader;
    private final Bookstore store;

    public MembershipSteps(Reader reader, BookstoreSession session) {
        this.reader = reader;
        this.store = session.store();
    }

    @Then("I am signed in as {string}")
    public void signedInAs(String name) {
        assertThat(reader.name()).isEqualTo(name);
    }

    @Then("{string} costs me {price}")
    public void costsMe(String title, Money expected) {
        BigDecimal factor = HUNDRED.subtract(reader.membership().discountPercent()).divide(HUNDRED);
        Money price = new Money(store.book(title).price().multiply(factor), store.currency());
        assertThat(price).isEqualTo(expected);
    }
}
