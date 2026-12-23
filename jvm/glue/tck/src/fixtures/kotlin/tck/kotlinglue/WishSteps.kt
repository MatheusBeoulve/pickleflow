package tck.kotlinglue

import io.github.pickleflow.glue.annotation.api.Glue
import io.github.pickleflow.glue.annotation.api.Then

/** Kotlin glue reaching only its own package's features. */
@Glue(visibility = Glue.Visibility.PACKAGE)
class WishSteps {

    @Then("the wish is granted")
    fun granted() {}
}
