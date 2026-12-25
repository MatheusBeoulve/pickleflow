/**
 * Micronaut Test integration for PickleFlow scopes: a scope runs as a test of a {@code @MicronautTest} class.
 */
module io.github.pickleflow.starter.micronaut.test {
    requires transitive io.github.pickleflow.starter.micronaut;
    requires transitive io.micronaut.micronaut_context;
    requires transitive io.micronaut.micronaut_aop;
    requires transitive io.micronaut.test.micronaut_test_core;
    requires transitive io.micronaut.test.micronaut_test_junit5;
    // @MicronautTest names its JUnit extension, read when the annotation is
    requires static org.junit.jupiter.api;

    exports io.github.pickleflow.starter.micronaut.test;
}
