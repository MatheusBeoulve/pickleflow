package tck.groovyglue

import io.github.pickleflow.gherkin.model.DocString
import io.github.pickleflow.glue.annotation.api.Around
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When
import io.github.pickleflow.platform.api.Execution

/** Groovy glue: steps and an around, read as Java's is. */
class WishlistSteps {

    @Given('a wishlist with {int} books')
    void wishlist(int count) {}

    @When('the wishlist note is:')
    void note(DocString note) {}

    @Then('the wishlist is shared with {string}')
    void shared(String friend) {}

    @Around(scope = 'rule')
    void around(Execution execution) {}

    @Then('the wishlist is empty')
    static void empty() {}
}
