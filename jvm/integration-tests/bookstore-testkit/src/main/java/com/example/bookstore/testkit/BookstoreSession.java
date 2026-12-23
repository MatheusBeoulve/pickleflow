package com.example.bookstore.testkit;

import com.example.bookstore.Bookstore;
import com.example.bookstore.testkit.tags.Currency;
import com.example.bookstore.testkit.tags.StoreCurrency;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.platform.api.Execution;

/**
 * The bookstore one scenario drives. The testkit's step classes take it in their constructors: as glue, it is one
 * instance per scenario whichever container the project uses.
 */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class BookstoreSession {

    private final Bookstore store = new Bookstore();

    public Bookstore store() {
        return store;
    }

    /**
     * Opens the store in the currency {@link Currency @Currency} chose, if any. A reader who leaves mid-scenario
     * leaves a cart behind: put the books back once the scenario is over.
     */
    @Around(scope = "scenario")
    @SuppressWarnings("resource") // the scenario owns its lifetime and closes it
    public void openTheStore(Execution scenario) throws Throwable {
        scenario.lifetime().findInstance(StoreCurrency.class).ifPresent(chosen -> store.sellIn(chosen.currency()));
        try {
            scenario.proceed();
        } finally {
            store.abandonCart();
        }
    }
}
