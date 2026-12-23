package tck.reach.notes;

import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.Then;

/** Library glue: it reaches the features of every build module. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class NoteSteps {

    @Then("a note is kept")
    public void kept() {}
}
