/**
 * Micronaut starter bundling {@code io.pickleflow.starter.micronaut.core} with the JUnit 5 runner.
 */
module io.pickleflow.starter.micronaut {
    requires transitive io.pickleflow.starter.micronaut.core;
    requires transitive io.pickleflow.runner.junit5;
}
