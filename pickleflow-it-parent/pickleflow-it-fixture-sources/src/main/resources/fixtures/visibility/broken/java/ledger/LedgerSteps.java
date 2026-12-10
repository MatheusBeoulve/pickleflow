package ledger;

import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Glue;

/** Project glue using a package converter, which cannot serve it. */
@Glue(visibility = Glue.Visibility.PROJECT)
public class LedgerSteps {

    @Given("the ledger books {amount}")
    public void book(Integer amount) {
    }
}
