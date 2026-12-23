package shop.card;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Glue;

/** Package glue on the class: reaches only the features in package {@code shop.card}. */
@Glue(visibility = Glue.Visibility.PACKAGE)
public class CardSteps {

    @Given("the card is charged")
    public void charged() {
    }
}
