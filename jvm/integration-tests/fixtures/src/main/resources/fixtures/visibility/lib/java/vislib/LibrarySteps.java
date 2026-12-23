package vislib;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Glue;

/** Library glue: reaches the features of every build module depending on this one. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class LibrarySteps {

    @Given("the library greets {word}")
    public void greet(String name) {
    }
}
