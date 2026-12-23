package com.example.bookstore.wishlists

import com.example.bookstore.Bookstore
import com.example.bookstore.Money
import com.example.bookstore.testkit.BookstoreSession
import io.github.pickleflow.gherkin.model.DataTable
import io.github.pickleflow.glue.annotation.api.DataTableType
import io.github.pickleflow.glue.annotation.api.DocStringType
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When

class WishlistSteps {

    /** A book a reader wants, and how badly. */
    static class Wish {
        String title
        int priority
    }

    /** Sharing settings, as the reader writes them in the app's YAML export. */
    static class Sharing {
        Map<String, String> settings
    }

    private final Bookstore store
    private List<Wish> wishes = []
    private Sharing sharing = new Sharing(settings: [:])

    WishlistSteps(BookstoreSession session) {
        this.store = session.store()
    }

    @DataTableType
    List<Wish> wishes(DataTable table) {
        table.asMaps().collect { row -> new Wish(title: row.title, priority: row.priority as int) }
    }

    @DocStringType(['yaml', 'yml'])
    Sharing sharing(String yaml) {
        new Sharing(settings: yaml.readLines().findAll { it.contains(':') }.collectEntries { line ->
            def (key, value) = line.split(':', 2)*.trim()
            [(key): value]
        })
    }

    @Given('my wishlist is:')
    void myWishlist(List<Wish> wished) {
        wishes = wished
    }

    @When('I move my top wish to the cart')
    void moveTopWish() {
        def top = wishes.min { it.priority }
        store.addToCart(top.title, 1)
        wishes.remove(top)
    }

    @When('I share my wishlist with:')
    void share(Sharing chosen) {
        sharing = chosen
    }

    @Then('my wishlist has {int} books')
    void wishlistHas(int count) {
        assert wishes.size() == count
    }

    @Then('my wishlist is visible to {string}')
    void visibleTo(String audience) {
        assert sharing.settings.visibility == audience
    }

    @Then('the cheapest wish costs {price}')
    void cheapestWish(Money expected) {
        def cheapest = wishes.collect { new Money(store.book(it.title).price(), store.currency()) }.min { it.amount() }
        assert cheapest == expected
    }
}
