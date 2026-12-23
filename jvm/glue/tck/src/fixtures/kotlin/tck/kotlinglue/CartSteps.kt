package tck.kotlinglue

import io.github.pickleflow.gherkin.model.DataTable
import io.github.pickleflow.glue.annotation.api.Around
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.ParameterType
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When
import io.github.pickleflow.platform.api.Execution

/** Kotlin glue: steps, a converter and an around, read as Java's is. */
class CartSteps {

    @ParameterType(value = "{isbn}", regexps = ["\\d{13}"])
    fun isbn(raw: String): String = raw

    @Given("a cart with {int} books")
    fun cart(count: Int) {}

    @When("the book {isbn} is added")
    fun add(isbn: String) {}

    @When("the cart holds:")
    fun holds(table: DataTable) {}

    @Then("the cart is checked out")
    fun checkout() {}

    @Around(scope = "feature")
    fun around(execution: Execution) {}

    companion object {
        @JvmStatic
        @Then("the shop is open")
        fun open() {}
    }
}
