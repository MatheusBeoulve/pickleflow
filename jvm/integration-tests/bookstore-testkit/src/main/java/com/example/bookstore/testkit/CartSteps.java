package com.example.bookstore.testkit;

import com.example.bookstore.Bookstore;
import com.example.bookstore.Money;
import com.example.bookstore.Order;
import com.example.bookstore.OutOfStockException;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/** Steps of a reader filling a cart and checking out. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class CartSteps {

    private final Bookstore store;
    private @Nullable Order order;
    private @Nullable OutOfStockException refusal;

    public CartSteps(BookstoreSession session) {
        this.store = session.store();
    }

    @When("I add {int} copies of {string} to my cart")
    public void addCopies(int copies, String title) {
        try {
            store.addToCart(title, copies);
        } catch (OutOfStockException e) {
            refusal = e;
        }
    }

    @When("I add {string} to my cart")
    public void addOne(String title) {
        addCopies(1, title);
    }

    @When("I check out")
    public void checkOut() {
        order = store.checkOut();
    }

    @Then("my cart total is {price}")
    public void cartTotalIs(Money expected) {
        Money total = store.cartTotal();
        if (!total.equals(expected)) {
            throw new AssertionError("expected a cart total of " + expected + ", but it is " + total);
        }
    }

    @Then("my order of {price} is confirmed")
    public void orderIsConfirmed(Money expected) {
        Order placed = Objects.requireNonNull(order, "no order was placed: check out first");
        if (!placed.total().equals(expected)) {
            throw new AssertionError("expected an order of " + expected + ", but it is " + placed.total());
        }
    }

    @Then("I am told {string} is out of stock")
    public void toldOutOfStock(String title) {
        String told = refusal == null ? "nothing" : String.valueOf(refusal.getMessage());
        if (!told.contains("\"" + title + "\"")) {
            throw new AssertionError("expected to be told \"" + title + "\" is out of stock, but was told " + told);
        }
    }
}
