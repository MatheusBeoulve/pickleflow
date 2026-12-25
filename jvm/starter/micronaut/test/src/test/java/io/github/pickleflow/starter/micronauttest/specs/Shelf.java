package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/** What only a {@link ShelfTest} context gives: other contexts lack the property it requires. */
@Singleton
@Requires(property = "contract.shelf")
public class Shelf {
}
