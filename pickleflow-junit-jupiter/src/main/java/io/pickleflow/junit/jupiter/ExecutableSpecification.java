package io.pickleflow.junit.jupiter;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a no-arg factory method returning {@code java.util.stream.Stream<? extends Node>} (such as
 * {@code Stream<Node>} or {@code Stream<Suite>}) for {@link PickleFlowTestEngine} to discover and run on the JUnit
 * Platform.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ExecutableSpecification {}
