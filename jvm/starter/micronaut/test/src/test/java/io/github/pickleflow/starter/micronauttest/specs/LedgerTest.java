package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

/** A test class with a database, its tests rolled back. */
@MicronautTest
@Property(name = "fixture.db", value = "rolledback")
public class LedgerTest {
}
