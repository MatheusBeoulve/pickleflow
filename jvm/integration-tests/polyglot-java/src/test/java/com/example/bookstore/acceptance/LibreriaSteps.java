package com.example.bookstore.acceptance;

import com.example.bookstore.Book;
import com.example.bookstore.Bookstore;
import com.example.bookstore.Money;
import com.example.bookstore.testkit.BookstoreSession;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import static org.assertj.core.api.Assertions.assertThat;

/** Pasos del equipo de Madrid. */
public class LibreriaSteps {

    private final Bookstore store;

    public LibreriaSteps(BookstoreSession session) {
        this.store = session.store();
    }

    @Given("que la librería vende {string} a {price}")
    public void vende(String title, Money price) {
        store.sellIn(price.currency());
        store.stock(new Book("", title, price.amount()), 10);
    }

    @When("añado {int} ejemplares de {string} al carrito")
    public void anado(int copies, String title) {
        store.addToCart(title, copies);
    }

    @Then("el total del carrito es {price}")
    public void total(Money expected) {
        assertThat(store.cartTotal()).isEqualTo(expected);
    }
}
