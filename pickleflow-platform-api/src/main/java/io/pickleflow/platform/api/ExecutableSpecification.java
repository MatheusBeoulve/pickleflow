package io.pickleflow.platform.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a no-arg factory method returning {@code java.util.stream.Stream<? extends TestNode>} (such as
 * {@code Stream<TestNode>} or {@code Stream<Suite>}) to be discovered and run by a test engine or runner.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ExecutableSpecification {}
