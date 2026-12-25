package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

/** A test class whose context has a recording listener. */
@MicronautTest
@Property(name = "fixture.listening", value = "true")
public class ListenedTest {
}
