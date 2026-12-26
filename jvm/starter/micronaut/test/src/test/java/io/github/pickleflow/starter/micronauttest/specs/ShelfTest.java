package io.github.pickleflow.starter.micronauttest.specs;

import io.github.pickleflow.platform.tck.ConfigurerContract.ContextGlue;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;

/**
 * A test class whose context alone gives a {@link Shelf}, by the property it sets; nothing to roll back. As glue, its
 * scope's object is the test instance, which {@link PreparedAsTest} tells so.
 */
@MicronautTest(transactional = false)
@Property(name = "contract.shelf", value = "on")
public class ShelfTest extends ContextGlue {

    /** @param shelf the context's */
    @Inject
    public ShelfTest(Shelf shelf) {
        super(shelf);
    }
}
