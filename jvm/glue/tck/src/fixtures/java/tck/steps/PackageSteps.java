package tck.steps;

import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Then;

/** Glue that reaches only the features of its own package. */
@Glue(visibility = Glue.Visibility.PACKAGE)
public class PackageSteps {

    @Then("the package step runs")
    public void runs() {}

    /** A static step needs no instance. */
    @Then("the static step runs")
    public static void staticRuns() {}
}
