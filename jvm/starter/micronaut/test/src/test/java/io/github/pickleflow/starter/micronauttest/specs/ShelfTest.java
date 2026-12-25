package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

/** A test class whose context alone gives a {@link Shelf}, by the property it sets; nothing to roll back. */
@MicronautTest(transactional = false)
@Property(name = "contract.shelf", value = "on")
public class ShelfTest {
}
