package tck.filters;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Where;

/** Filters that cannot be read: WHERE_INVALID. */
public class FilterSteps {

    @Given("a broken filter")
    @Where("@a and")
    public void broken() {}

    @Given("a filter by a member without a default")
    @Slow("@b")
    public void composed() {}
}
