package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

/** A test class with a database, its tests committed. */
@MicronautTest(rollback = false)
@Property(name = "fixture.db", value = "kept")
public class KeptLedgerTest {
}
