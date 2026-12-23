package com.example.bookstore.testkit;

import com.example.bookstore.Bookstore;
import com.example.bookstore.testkit.BookstoreTypes.StockedBook;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Then;

import java.util.List;

/** Steps that set up and check what the store sells. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class CatalogSteps {

    private final Bookstore store;

    public CatalogSteps(BookstoreSession session) {
        this.store = session.store();
    }

    @Given("the catalog has these books:")
    public void theCatalogHas(List<StockedBook> books) {
        for (StockedBook stocked : books) {
            store.stock(stocked.book(), stocked.copies());
        }
    }

    @Then("{string} has {int} copies left")
    public void copiesAreLeft(String title, int copies) {
        int left = store.stockOf(title);
        if (left != copies) {
            throw new AssertionError("expected " + copies + " copies of \"" + title + "\" left, but " + left + " are");
        }
    }
}
