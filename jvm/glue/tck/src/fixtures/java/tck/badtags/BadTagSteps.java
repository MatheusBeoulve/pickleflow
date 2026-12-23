package tck.badtags;

import io.github.pickleflow.glue.annotation.api.Given;

/** A step filtered by the tags that cannot be. */
public class BadTagSteps {

    @Given("a flaky browser")
    @Flaky
    @Browser
    @Unreadable
    public void flakyBrowser() {}
}
