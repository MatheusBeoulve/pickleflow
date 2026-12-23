package tck.tags;

import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.indexer.api.ConfiguredBy;

/** Steps for features with tags, with a configurer of their own. */
@ConfiguredBy(value = DatabaseConfigurer.class, order = 1)
public class TaggedSteps {

    @Given("a database")
    @Database(access = "READ")
    public void database() {}
}
