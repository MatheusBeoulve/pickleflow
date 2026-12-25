package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

/** A test class asking for a fresh context for each test. */
@MicronautTest(rebuildContext = true)
public class RebuiltTest {
}
