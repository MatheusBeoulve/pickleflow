package io.github.pickleflow.starter.springtest.found;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

/**
 * Specs whose {@code @SpringBootTest} names no classes, so Spring Boot finds {@link FoundApplication} for each,
 * recording what it found in the AOT test attributes the JVM shares.
 */
public final class FoundSpecs {
    /** The specs, each found on its own. */
    public static final List<Class<?>> ALL = List.of(
        Spec0.class,
        Spec1.class,
        Spec2.class,
        Spec3.class,
        Spec4.class,
        Spec5.class,
        Spec6.class,
        Spec7.class,
        Spec8.class,
        Spec9.class,
        Spec10.class,
        Spec11.class,
        Spec12.class,
        Spec13.class,
        Spec14.class,
        Spec15.class);

    private FoundSpecs() {}

    /** The configuration every spec finds. */
    @SpringBootConfiguration
    public static class FoundApplication {}

    @SpringBootTest
    public static class Spec0 {}

    @SpringBootTest
    public static class Spec1 {}

    @SpringBootTest
    public static class Spec2 {}

    @SpringBootTest
    public static class Spec3 {}

    @SpringBootTest
    public static class Spec4 {}

    @SpringBootTest
    public static class Spec5 {}

    @SpringBootTest
    public static class Spec6 {}

    @SpringBootTest
    public static class Spec7 {}

    @SpringBootTest
    public static class Spec8 {}

    @SpringBootTest
    public static class Spec9 {}

    @SpringBootTest
    public static class Spec10 {}

    @SpringBootTest
    public static class Spec11 {}

    @SpringBootTest
    public static class Spec12 {}

    @SpringBootTest
    public static class Spec13 {}

    @SpringBootTest
    public static class Spec14 {}

    @SpringBootTest
    public static class Spec15 {}
}
