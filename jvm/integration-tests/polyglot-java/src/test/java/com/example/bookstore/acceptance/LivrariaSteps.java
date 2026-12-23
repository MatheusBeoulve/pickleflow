package com.example.bookstore.acceptance;

import com.example.bookstore.Book;
import com.example.bookstore.Bookstore;
import com.example.bookstore.Money;
import com.example.bookstore.testkit.BookstoreSession;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import static org.assertj.core.api.Assertions.assertThat;

/** Passos da equipe de São Paulo. */
public class LivrariaSteps {

    private final Bookstore store;

    public LivrariaSteps(BookstoreSession session) {
        this.store = session.store();
    }

    @Given("que a livraria vende {string} por {price}")
    public void vende(String title, Money price) {
        store.sellIn(price.currency());
        store.stock(new Book("", title, price.amount()), 10);
    }

    @When("adiciono {int} exemplares de {string} ao carrinho")
    public void adiciono(int copies, String title) {
        store.addToCart(title, copies);
    }

    @Then("o total do carrinho é {price}")
    public void total(Money expected) {
        assertThat(store.cartTotal()).isEqualTo(expected);
    }
}
